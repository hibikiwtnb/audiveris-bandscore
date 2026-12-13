# Audiveris-Bandscore

中文 | [English](README.en.md)

> [!IMPORTANT]
> **AI agent 請先讀這段**：轉譜時**不要直接執行 Audiveris**。先完整讀 [`skill/SKILL.md`](skill/SKILL.md)，在 `skill/` 目錄下從 Step 0 起依序執行：準備頁面圖 → 整理這首歌的資料（`song_metadata.md`、`audiveris_hints.txt`）→ 讀譜 → 後處理 → 驗收。前置步驟提供聲部、歌詞、鼓、音色的資訊，跳過的話這些都會讀錯。
>
> **AI agents, read this first:** when asked to convert a score, do **not** run Audiveris directly. Read [`skill/SKILL.md`](skill/SKILL.md) in full and follow its steps in order from Step 0, inside `skill/`. The preparation steps give the parts, lyrics, drums and instruments; skipping them makes all of these come out wrong.

針對**樂團譜／鍵盤譜（bandscore）**改修的 [Audiveris](https://github.com/Audiveris/audiveris) 分支。
目標是讓 OMR 直接輸出**可以在 MuseScore 正確播放的 MusicXML**，把原本辨識完還得手動修補的問題，移到 Audiveris 核心裡一次解決。

- **目前版本**：[v5.12.0-bandscore.4](https://github.com/hibikiwtnb/audiveris-bandscore/releases/tag/v5.12.0-bandscore.4)，在上一版之後新增 22 個提交；本版動到 Audiveris 引擎（`app/`），macOS arm64、macOS x64、Windows x64 預編譯 zip 見該 Release。
- **本版重點**：樂隊譜辨識提速 21%–33%——`CrossTemplate` 改用補齊的小節帶、缺口預篩與平行掃描，多聲部樂隊譜整首 OMR 時間約從 22–34 分鐘降到 15–23 分鐘；新增可選的 OpenCV（Bytedeco）路徑，多曲實測輸出 MusicXML 完全相同、整體速度差異可忽略（提速來自 Java 端），故預設關閉，加 `-Daudiveris.opencv=true` 才啟用；`skill/` 新增從總譜掃描擷取單一樂器聲部（`extract_parts.py`）、合併首頁作者資訊到標題框、`verify_musescore.py` 對異常小節長度回報失敗，並支援一字一音歌詞提示與漏掉伴奏聲部的稽核。
- 基底：上游 Audiveris **5.12.0**（`598d16410`），改動見第 2 節
- 分支：`bandscore`（預設分支）
- 授權：與上游相同，[AGPL-3.0](LICENSE)
- **下載**：預編譯 zip 在 [v5.12.0-bandscore.4 Release](https://github.com/hibikiwtnb/audiveris-bandscore/releases/tag/v5.12.0-bandscore.4)，共三份：[Audiveris-Bandscore-macos-arm64.zip](https://github.com/hibikiwtnb/audiveris-bandscore/releases/download/v5.12.0-bandscore.4/Audiveris-Bandscore-macos-arm64.zip)、[Audiveris-Bandscore-macos-x64.zip](https://github.com/hibikiwtnb/audiveris-bandscore/releases/download/v5.12.0-bandscore.4/Audiveris-Bandscore-macos-x64.zip)、[Audiveris-Bandscore-windows-x64.zip](https://github.com/hibikiwtnb/audiveris-bandscore/releases/download/v5.12.0-bandscore.4/Audiveris-Bandscore-windows-x64.zip)（需要 Java 25）；播放與檢查請搭配 [MuseScore-Bandscore](https://github.com/hibikiwtnb/MuseScore/releases)
- **AI 轉譜流程**：[`skill/`](skill/README.md) 是給 AI agent 的作業手冊和工具，把樂隊總譜 PDF 一路轉成可播放的 MusicXML；圖解說明書可以[線上閱讀](https://hibikiwtnb.github.io/audiveris-bandscore/)（原始檔在 [`skill/docs/guide/`](skill/docs/guide/index.html)）
- **對照校閱**：[`skill/tools/proof_pairs.py`](skill/tools/proof_pairs.py) 把 OMR 結果切成「原譜一行（約 4 小節）× 最多兩行譜表」的單位，上半是原譜、下半是同樣小節的 MusicXML 渲染，小節線上下對齊，`%`、行首譜號調號都和原譜一樣，另附音符清單。校對（人或 AI agent）只要找上下的不同。
- 回報問題、提議改進：[CONTRIBUTING.md](CONTRIBUTING.md)

---

## 1. 背景

Audiveris 是最常用的開源 OMR 引擎，但拿來處理日式樂團譜、鍵盤譜時，會反覆遇到同一批問題，輸出的 MusicXML 幾乎無法直接使用：

- **聲部錯位**：樂團譜每行只印出有演奏的樂器，樂器名又常被 OCR 讀錯（`Str. I` → `Str. l`）。Audiveris 無法把各行、各頁的譜表對應到同一個聲部，結果是聲部數量對不上、內容跑到別的聲部，合併成整首曲子後完全亂掉。
- **拍號遺失**：頁面開頭沒有印拍號時（逐頁辨識的第 2 頁起都是如此），整頁沒有拍號，小節時值無從檢查。
- **一個錯誤污染整個小節**：某聲部多讀或漏讀一個音符，該小節所有聲部的整小節休止符會跟著變長或變短，整格時值全錯，播放時各聲部互相錯開。
- **鬼休止符聲部**：有實音的譜表上多出只有休止符的 voice，MuseScore 播放游標跑亂、聲部上下倒置。
- **文字辨識差**：Tesseract 對和弦名（`Bbadd9`、`E sus4`）、排練記號辨識率低，排練記號甚至被讀成漢字；`pizz.`、`Woodwind` 等譜面文字被當成歌詞；部分表情、速度文字直接遺失。
- **結構誤判**：演奏法延續線（`— pizz. —↓`）被當成 1、2 房子，播放時多出反覆；只在部分譜表出現的 `%` 小節反覆被展開成 4/4 裡 8 拍的小節。
- **崩潰**：特定頁面在辨識或匯出時拋出 NPE、陣列越界，整頁或整小節沒有輸出。

本分支的做法是：**能在源頭修的就在源頭修**，直接改 Audiveris 的辨識與匯出邏輯，而不是事後修補輸出的 XML。

輸入提示類的功能都是 **opt-in** 的 `-constant` 開關，不設定就與上游行為相同；文字與符號辨識、匯出修正、穩定性與速度的修補則預設生效（見第 2 節各表的「設定」欄，設定方式見 [USAGE.md](USAGE.md)）。

---

## 2. 改進點總覽

本分支在上游 5.12.0 之上有 95 個改動程式碼的提交。扣掉一組加了又撤回的、一個只改換行格式的、一個移除快取檔的，實際是 91 個 patch，整理成 2.2 起的 11 類、44 項改進：

| 類別 | 改進項數 | Commit 數 |
|---|---|---|
| 聲部與歌詞（2.2–2.3） | 5 | 8 |
| 文字與和弦名（2.4–2.5） | 8 | 21 |
| 鼓與吉他（2.6–2.7） | 10 | 27 |
| 調號、節奏與符號（2.8–2.10） | 18 | 31 |
| 穩定性與速度（2.11–2.12） | 3 | 10 |
| **合計** | **44** | **91** |

有 6 個 commit 同時改到兩類，所以各類的 commit 數加起來比合計多。

### 2.1 整體效果

以下數字都是用同一批輸入圖片，比較上游 Audiveris 5.11.0 的行為與本分支的輸出，兩邊都沒有經過任何後處理（這組數字在本分支合併上游 5.12.0 之前測得）。

**樂譜結構**：一份 21 頁、5 個聲部（鋼琴大譜表＋弦樂、合成器各兩部）的鍵盤樂團譜，每頁逐頁辨識。

| 指標 | 上游 | 本分支 |
|---|---|---|
| 聲部總數（21 頁 × 5 聲部，正解 105） | 139 | **105** |
| 聲部數量錯誤的頁 | 10 / 21 | **0** |
| 小節時值錯誤的比例 | 23%（391 / 1633） | **6%**（109 / 1755） |
| 被其他聲部污染的整小節休止符 | 261 | **16** |
| 鬼休止符小節 | 24 | **0**（5140 個音符全數保留） |
| 和弦名數量 | 96 | **227** |
| 誤判的雜訊文字 | 48 | **10** |
| 排練記號 | 約 3 個正確，其餘誤讀（`Al`、`El`、重複的 `D1`） | **7 個全部正確** |
| 崩潰頁 | 2 | **0** |

**文字辨識**：6 頁樂團譜、鍵盤譜人工標註後，比較兩種 OCR 引擎（同樣是 Audiveris 實際送給 OCR 的影像）。

| 類別 | Tesseract（上游） | PaddleOCR（本分支） |
|---|---|---|
| 和弦名 | 54 / 91（59%） | **82 / 91（90%）** |
| 樂器名 | 31 / 84（37%） | **64 / 84（76%）** |
| 排練記號 | 1 / 7 | **7 / 7** |
| 演奏指示 | 20 / 37 | **29 / 37** |
| 雜訊 token | 305 | **172** |
| 每頁耗時 | 約 1 秒 | 約 12 秒 |

樂器名剩下的錯誤幾乎都是 `II` 被讀成 `11`、`ll`，`partsHint` 已能容忍。PaddleOCR 較慢，換來的是文字結果大多可以直接使用。

以下各表列出相對上游的改進，依處理的對象分類。**設定**欄：「預設」表示不需要做任何事；其餘點下去是 [USAGE.md](USAGE.md) 裡的設定方式。

### 2.2 聲部

| 改進 | 效果 | 設定 |
|---|---|---|
| 聲部對應修正 | • 每行只印出部分樂器的樂團譜，現在可以把每行的譜表對到正確的聲部，聲部數量不再對不上<br>• 改善了樂器名被 OCR 讀錯時，聲部對不上的問題 | [`partsHint`](USAGE.md#partshint) |
| TAB 聲部保留 | • 修正了 TAB 沒被認出、或被拆成獨立聲部時，吉他聲部的譜表數不對的問題 | [`:tab`](USAGE.md#tab) |
| 音色指定 | • 現在可以指定每個聲部匯出的 General MIDI 音色<br>• 沒有指定時，單行譜表的聲部用人聲音色、其他用鋼琴音色 | [`:gm`](USAGE.md#gm) |

### 2.3 歌詞

| 改進 | 效果 | 設定 |
|---|---|---|
| 識別位置修正 | • 只有標記為有歌詞的譜表（數量不限）下方的文字才會成為歌詞，`pizz.`、`Woodwind` 等譜面文字不再被掛到音符上 | [`:lyrics`](USAGE.md#lyrics) |
| 誤認符號修正 | • 歌詞裡的假名、標點不再被認成重音、斷音等記號 | 預設 |

### 2.4 文字

| 改進 | 效果 | 設定 |
|---|---|---|
| 文字識別精度改善 | • 文字辨識改用 PP-OCR，和弦名、樂器名、排練記號的辨識率大幅提升<br>• 日文歌詞改用歌詞專用模型逐音節辨識，可以只輸出指定的字種<br>• 歌詞下方的延音線不再被讀成文字<br>• OCR 服務可以放在另一台電腦 | 預設；歌詞需要 [`lyricsScripts`](USAGE.md#lyricsscripts) |
| 文字歸屬修正 | • 譜表間的短字（D.S.、2x、音色名）現在會掛到所在的小節，不再被當成整頁的標題<br>• 修正了附近沒有和弦時文字會被丟掉的問題<br>• TAB 的品格數字、只有線條和括號的行不再被當成文字匯出 | 預設 |
| 文字大小修正 | • 修正了 OCR 框錯誤時，譜表中間出現超大文字的問題<br>• 修正了標題、和弦名偶爾出現超大字級的問題 | 預設 |
| 排練記號識別改善 | • 方框排練記號現在可以正確辨識，不再被讀成 `Al`、`El` 或和弦名<br>• 旁邊的和弦名不再讀到方框的框線<br>• 修正了方框記號被歸到前一小節的問題 | 預設 |
| 滑音記號匯出 | • `gliss.` 和吉他的 `S` 現在匯出成兩個音之間的滑音線，MuseScore 會播放 | 預設 |

### 2.5 和弦名

| 改進 | 效果 | 設定 |
|---|---|---|
| 和弦名識別改善 | • 現在支援 `add2`、`add9`、`add11` 等加音和弦<br>• 修正了中間有空隙的和弦名（`E sus4`）被拆成兩段文字的問題<br>• 改善了和弦名中 ♭ 的 OCR 識別率極低的問題<br>• 小字的 ♭ 現在可以用書的模板識別，OCR 讀丟的 ♭ 也能補回<br>• 和弦名被 OCR 讀錯的常見情形現在會修回來再辨識：`$`、`^` 或根音後的 `-` 其實是 #（`F$m`、`C-m7`），m7 後面的 `(>5)`、`(65)`、`(5)` 其實是 (b5)；原本這些和弦名整行變成普通文字匯出 | 預設；模板需要 [`openingFifths`](USAGE.md#openingfifths) |
| 和弦名位置修正 | • 長音上方的幾個和弦名，現在會對到各自的拍點，不再全部疊在長音開頭 | 預設 |
| 和弦名匯出修正 | • 修正了 6(9) 和弦在 MuseScore 裡顯示成 `69()` 的問題 | 預設 |

### 2.6 鼓與打擊樂

| 改進 | 效果 | 設定 |
|---|---|---|
| 鼓譜表匯出 | • 鼓聲部現在匯出成打擊樂譜號和鼓的音色，不管譜面印的是什麼譜號（樂團譜的鼓常用低音譜號）<br>• 一頁有多個鼓聲部時，每個聲部用自己的鼓音色定義 | [`:drums`](USAGE.md#drums) |
| 叉頭識別改善 | • 鼓譜表上的符頭現在照鼓組的位置找，hi-hat、crash 的叉頭也找<br>• 現在可以用從這本書做的模板找叉頭，印刷深淺不影響<br>• 被譜線穿過、踩在加線上的叉頭現在也找得到<br>• 修正了叉頭的符桿、附點被接錯，以及叉頭的腳被當成附點的問題<br>• 修正了單獨的 hi-hat 失去符桿的問題<br>• 模板資料夾的路徑寫錯時，現在會報錯停止 | [`templateDir`](USAGE.md#templatedir) |
| 本書的鼓譜對應 | • 本書寫法和一般鼓譜不同時（例如 hi-hat 寫在最上線），現在可以用自己的對應表覆蓋 | [`templateDir`](USAGE.md#templatedir) |
| 一線譜識別 | • 現在可以辨識只有一條線的打擊樂譜表，以及線上的叉頭<br>• 修正了五線譜的線被誤認成一線譜的問題<br>• 修正了頁面輕微翹曲時一線譜被丟掉、整串連結線被當成一線譜的問題<br>• 一線譜的小節線沒有連到上面的鼓譜表時，不再被當成另一個系統（整頁小節數加倍、打擊樂落在其他聲部之後） | [`:oneline`](USAGE.md#oneline) |
| 開合記號誤認修正 | • 鼓譜表上方的 hi-hat 開合記號（`+`、`o`）不再被當成文字匯出 | [`:drums`](USAGE.md#drums) |
| 音色編號修正 | • 修正了所有鼓音色都差一號，播放時大鼓、hi-hat 變成別的鼓的問題 | 預設 |

### 2.7 吉他

| 改進 | 效果 | 設定 |
|---|---|---|
| 斜線符頭識別 | • 現在可以辨識吉他譜的斜線（照這個節奏再彈前一個和弦），匯出為斜線符頭，節奏照一般音符計算 | [`templateDir`](USAGE.md#templatedir) |
| capo 移調 | • 夾 capo 的吉他現在保留自己寫的調號，不會被其他聲部的調號蓋掉 | [`:capo`](USAGE.md#capo) |
| 譜表線距 | • TAB 的線距比五線譜寬時，五線譜現在不再被當成小譜表（cue／ossia）處理，加線上的音符不再整串漏掉<br>• 每一行譜表（五線譜、TAB）現在都用自己的線量出來的線距，修正了五線譜被當成 TAB 的大小去找符頭、加線和調號，整頁辨識變差的問題 | 預設 |
| 降音調弦 | • 降半音（或更多）調弦的吉他、貝斯現在保留自己寫的調號，例：歌寫 A♭、吉他寫 A，不會被統一成同一個調號 | [`:down`](USAGE.md#down) |

### 2.8 調號

| 改進 | 效果 | 設定 |
|---|---|---|
| 調號識別改善 | • 修正了印得很淡的降記號直桿在譜線處斷開，只讀到一兩個降記號的問題 | 預設 |
| 調號模板 | • 有本書的 ♯、♭ 模板時，每行開頭的調號改成在固定位置比對模板來讀，被譜線切斷的 ♭ 不再少算、緊貼在後面的臨時記號不再多算<br>• 7 個位置一次全部看完再判斷（不再遇到一個沒對上就停），中間一個比對偏低也能算進去；位置照本書量好的 `key_layout.txt` | [`templateDir`](USAGE.md#templatedir) |
| 各譜表調號統一 | • 同一小節的所有譜表現在用同一個調號，漏認調號的譜表不再照 C 大調輸出<br>• 小號、薩克斯風、法國號等移調樂器，照聲部名稱換算成自己的調號<br>• 修正了行中的轉調被延到下一行才生效的問題 | 預設 |

### 2.9 小節與節奏

| 改進 | 效果 | 設定 |
|---|---|---|
| 預設拍號 | • 頁面開頭沒有印拍號時，現在可以用指定的拍號，逐頁辨識不再整頁失去時值檢查 | [`defaultTimeSignature`](USAGE.md#defaulttimesignature) |
| 開頭拍號用 OCR 確認 | • 每行開頭的拍號數字另外用 OCR 讀一次，過半數譜表讀到同一個拍號時以它為準；修正了 4/4 在所有譜表都被認成 2/4、整頁小節超長的問題（少女歌劇總譜 p01 被丟掉的符頭 212 → 10） | 預設 |
| 連音修正 | • 修正了符頭被誤認成三連音記號，造成小節時值錯誤的問題 | 預設 |
| 連音數字被當成文字 | • OCR 讀成文字的單獨「3」「6」（包括「-3-」這種帶括線碎片的），附近有和弦時改成連音記號；以前連音整個不見，小節超長，排不進聲部的和弦被整個丟掉（少女歌劇總譜 p02 被丟掉的符頭 57 → 16）<br>• OCR 把上下兩行的「3」併成一句時也逐字處理 | 預設 |
| 整小節休止符時值修正 | • 某個聲部多讀或漏讀音符時，其他聲部的整小節休止符不再跟著變長或變短 | 預設 |
| 空譜表補休止符 | • 某行譜表在一個小節裡什麼都沒有時，現在會補上整小節休止符，各譜表長度一致 | 預設 |
| 多餘休止符聲部消除 | • 有音符的譜表上只有休止符的多餘聲部現在會被丟掉，MuseScore 的播放游標和聲部上下順序不再錯亂 | 預設 |
| `%` 小節反覆修正 | • 修正了只出現在部分譜表的 `%` 展開成 4/4 裡 8 拍的問題<br>• `%` 現在寫入重複的小節數，支援的軟體可以顯示成 `%` 記號<br>• 修正了前一個聲部以 `%` 結束時，下一個聲部開頭的 `%` 照抄不到內容的問題<br>• 修正了補上的整小節休止符疊在照抄的音符上的問題<br>• `%` 依譜表、依小節標記：每個譜表各自寫反覆的起訖（`measure-style number`），只有真的畫了 `%` 的譜表、小節才算；照抄的內容是該譜表前一個沒有 `%` 的小節 | 預設 |
| 第二遍音符（2x） | • 括號裡標「2x」的第二遍音符現在匯出成 MusicXML 的 `time-only`：第一遍、第二遍各自時值正確，MuseScore 可以分遍播放，不再讓小節超長<br>• `D.S.x` 或排不滿一個小節時，可以改成略過第二遍音符，只保留第一遍 | 預設；略過用 [`dropParenthesized`](USAGE.md#dropparenthesized) |

### 2.10 其他符號

| 改進 | 效果 | 設定 |
|---|---|---|
| 休止符誤認修正 | • 四分休止符不再被認成空心符頭<br>• 譜面上的文字不再被認成很寬的二分休止符<br>• 夾在兩個同音高符頭之間的連結線殘段，不再被認成全休止符或二分休止符（少女歌劇總譜 p11 被丟掉的符頭 27 → 5） | 預設 |
| 全音符漏認修正 | • 沒有符桿的符頭（全音符、倍全音符）恢復加分，模板比對合格的全音符不再被當成弱候選丟掉（21 頁鍵盤樂團譜：全音符 145 → 316）<br>• 全音符改用內建的全音符範本在灰階頁上找（比對符頭中段和整顆符頭，和弦裡上下相貼的也找得到），取代二值化比對；某本書太特別時可以放自己的 `whole.png` 蓋過（同一首的 p13、p14：全音符全部找到，多找到一顆被連結線壓住的，原本放在還原記號上的 2 顆假全音符消失）<br>• 印在譜線之間的文字（例：空小節裡的 `Add Sequenced Synth.`）可以另外用 OCR 讀出來，刪掉字母上的假全音符（預設關閉，`SheetScanner.scanStaves`，多一次 OCR） | 預設 |
| 演奏記號歸屬修正 | • 重音、斷音等記號不再連到遠處別的聲部的音符 | 預設 |
| 房子誤認修正 | • 現在可以關閉房子偵測，避免 `— pizz. —↓` 之類的延續線被當成 1、2 房子<br>• 修正了沒被認出的 TAB 或一線譜的線被當成房子，搶走各聲部小節線的問題 | 關閉偵測需要 [`endings`](USAGE.md#endings) |
| 八度線匯出 | • 8va／8vb 現在會照虛線的實際結束位置，在最後一個涵蓋的音符之後匯出 `stop`；整段播放維持移八度，後處理也不會再把它當成沒有結尾的碎片刪掉<br>• 只印「8va →」而沒有虛線的指示，不再被當成八度線 | 預設 |
| D.S.／Coda 播放結構 | • 本書有 `segno.png`、`coda.png` 時，系統最上方的導返與 Coda 記號用模板確認，分類器沒認出也能匯出 `<segno>`／`<coda>` 和具名的 `<sound segno=...>`／`<sound coda=...>`<br>• 記號在譜表上方、不一定正好壓在小節線上時，接到最近的譜表小節線<br>• `D.S.`、`D.C.`、`To Coda`／`to ⊕`、`Fine` 在該小節尾匯出 `dalsegno`、`dacapo`、`tocoda`、`fine`<br>• `D.S.①x`、`2x` 這類第幾遍才演奏的文字不當成跳轉<br>• `D sus 4`、`Dcm7` 這類 D 開頭的和弦名稱不當成 D.S.／D.C. | [`templateDir`](USAGE.md#templatedir)（記號模板） |

### 2.11 穩定性

| 改進 | 效果 | 設定 |
|---|---|---|
| 崩潰修正 | • 修正了房子線段退化時程式崩潰的問題<br>• 修正了部分 `.omr` 檔載入失敗的問題<br>• 修正了漸強、漸弱記號的結尾讓整小節匯出失敗的問題<br>• 修正了 OCR 字框超出影像時程式崩潰的問題<br>• 修正了小節線被移除後整頁辨識中止的問題<br>• 修正了部分速度記號、無法歸類的文字行、找不到所屬譜表的弧線讓程式崩潰的問題<br>• 修正了最短音是二分或全音符的頁匯出時值單位為 0 的問題 | 預設 |

### 2.12 速度

| 改進 | 效果 | 設定 |
|---|---|---|
| OCR 加速 | • PP-OCR 在 CPU 上現在能使用 oneDNN 加速（Windows 除外）<br>• PP-OCR 現在可以用 GPU 執行，每頁 OCR 從約 50 秒縮短到約 3 秒，結果和 CPU 完全相同 | GPU 需要 [`--device`](USAGE.md#paddleocr-服務) |
| 符槓步驟加速 | • 找符槓前的影像閉運算改成逐列計算，BEAMS 步驟每頁從約 5.4 秒縮短到約 2.3 秒，輸出完全相同 | 預設 |

---

## 3. 建置與使用

### 建置

預編譯版本在 [Releases](https://github.com/hibikiwtnb/audiveris-bandscore/releases)。自己建置需要 **JDK 25**（上游的要求）。

```bash
./gradlew :app:installDist -x test
# 產物：app/build/install/app/bin/Audiveris
```

> 原始碼檔為 CRLF 換行，手動修改時請保持。

### 啟動 PaddleOCR 服務（預設的 OCR 引擎）

```bash
pip install paddleocr pillow numpy     # 建議放在獨立 venv
python dev/paddleocr/paddle_ocr_server.py --port 8868   # 給別台機器用時加 --host 0.0.0.0
curl http://127.0.0.1:8868/health      # 回應 "ok <det> <rec> lyrics=<lyrics-rec>"
```

### 批次執行範例

```bash
Audiveris -batch -export -output out/ \
  -constant org.audiveris.omr.sheet.rhythm.PageRhythm.defaultTimeSignature=4/4 \
  -constant "org.audiveris.omr.score.PartCollation.partsHint=Vocal|Vo.:1:lyrics; A.Piano|A.pf:2; Strings I|Str. I:1" \
  -constant org.audiveris.omr.text.TextBuilder.lyricsScripts=hiragana,katakana,punct \
  -constant org.audiveris.omr.sheet.ProcessingSwitches.endings=false \
  -- page01.png
```

各常數的寫法與規則見 [USAGE.md](USAGE.md)。

已存好的 `.omr` 若只需要套用新的匯出邏輯，不必重跑 OMR（改了 `partsHint` 或 `templateDir` 則要重跑）：

```bash
Audiveris -batch -export -output out/ -- page01.omr
```

---

## 4. 與上游的關係

- 本分支只修改與樂團譜相關的辨識與匯出；介面、編輯器、其他步驟沿用上游。
- 上游的安裝、使用與編輯器操作請看 [Audiveris Handbook](https://audiveris.github.io/audiveris/)。
- 上游專案：[Audiveris/audiveris](https://github.com/Audiveris/audiveris)。注意：`audiveris.com`、`audiveris.net` 與 Audiveris 無關，疑似詐騙網站。
