//------------------------------------------------------------------------------------------------//
//                                                                                                //
//                                    C r o s s T e m p l a t e                                   //
//                                                                                                //
//------------------------------------------------------------------------------------------------//
// <editor-fold defaultstate="collapsed" desc="hdr">
//
//  Copyright © Audiveris 2026. All rights reserved.
//
//  This program is free software: you can redistribute it and/or modify it under the terms of the
//  GNU Affero General Public License as published by the Free Software Foundation, either version
//  3 of the License, or (at your option) any later version.
//
//  This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
//  without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
//  See the GNU Affero General Public License for more details.
//
//  You should have received a copy of the GNU Affero General Public License along with this
//  program.  If not, see <http://www.gnu.org/licenses/>.
//------------------------------------------------------------------------------------------------//
// </editor-fold>
package org.audiveris.omr.sheet.note;

import org.audiveris.omr.glyph.Glyph;
import org.audiveris.omr.glyph.Shape;
import org.audiveris.omr.math.GeoUtil;
import org.audiveris.omr.glyph.ShapeSet.HeadMotif;
import static org.audiveris.omr.image.PixelSource.BACKGROUND;
import static org.audiveris.omr.run.Orientation.VERTICAL;
import org.audiveris.omr.run.RunTable;
import org.audiveris.omr.run.RunTableFactory;
import org.audiveris.omr.score.DrumSet;
import org.audiveris.omr.sheet.Sheet;
import org.audiveris.omr.sheet.Staff;
import org.audiveris.omr.sig.inter.HeadInter;
import org.audiveris.omr.WellKnowns;
import org.audiveris.omr.util.ByteUtil;
import org.audiveris.omr.util.UriUtil;
import org.audiveris.omr.util.HorizontalSide;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ij.process.ByteProcessor;

import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.global.opencv_imgproc;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

/**
 * Class <code>CrossTemplate</code> finds the cross heads of a drum staff by matching a
 * template made from the book itself (all the songs of a printed book share the same font).
 * <p>
 * The template folder holds <code>cross.png</code>: a square just holding the X (ink dark,
 * drawn at a staff interline of {@link #INTERLINE} pixels), the average of a few examples picked
 * by eye on the book's pages. Every pixel of the square is matched.
 * It may also hold <code>cross_line.png</code> (a cross crossed by a staff line or ledger) and
 * <code>cross_ledger.png</code> (a cross standing on a short thick ledger): the same symbol
 * looks different there. At every place all are tried, the best correlation counts.
 * They are made once per book by <code>tools/learn_template.py</code> (skill/).
 * <p>
 * Templates and page are gray, never binarized: the page darkness (0 white .. 1 black) after a
 * 3x3 median, as when learning.
 * Horizontal lines (staff lines, ledgers) are erased (made white) where white above and
 * below, then the template is matched (normalized correlation, which does not depend on how dark
 * the print is) around every drum-set pitch where a cross motif is defined. A match is kept when
 * its correlation reaches the minimum grade and the notches of the X are white (a black head
 * fills them).
 * <p>
 * The same matching finds the slashes of a guitar staff (the previous chord again, with the
 * slash rhythm) with <code>slash.png</code>, around the pitches given by the caller.
 * <p>
 * It also finds the hollow heads of a 5-line staff: whole notes with <code>whole.png</code>
 * (and <code>whole_line.png</code>, crossed by a line), half note heads with
 * <code>void.png</code> (and <code>void_line.png</code>). The notches are then the hole of the
 * head, which a black head fills. These heads are looked for at every ordinate of the staff band,
 * a place being first checked on a few of its pixels (some ink on the head body, a white hole).
 * Their lines are not erased (a whole note between two staff lines touches both): the templates
 * hold them, made by <code>tools/learn_template.py --keep-lines</code>, and only the core of the
 * head (its sides and hole) is matched, since the heads of a chord touch it above and below.
 */
public class CrossTemplate
{
    //~ Static fields/initializers -----------------------------------------------------------------

    private static final Logger logger = LoggerFactory.getLogger(CrossTemplate.class);

    /** Staff interline of the template images. */
    public static final int INTERLINE = 20;

    /** Gray level below which a pixel is ink: only to locate lines and to shape the glyph. */
    private static final int INK_GRAY = 160;

    /** Gray level below which a pixel may belong to a (pale) staff line or ledger. */
    private static final int LINE_GRAY = 200;

    /** Darkness of INK_GRAY. */
    private static final double INK_DARK = 1 - (INK_GRAY / 255.0);

    /** Darkness of LINE_GRAY. */
    private static final double LINE_DARK = 1 - (LINE_GRAY / 255.0);

    /** Maximum mean darkness in the notches of the X. */
    private static final double MAX_NOTCH_INK = 0.25;

    /**
     * Maximum mean darkness in the hole of a hollow head: on the gray page a small hole is never
     * white (a black head, its hole filled, is far darker; the correlation tells them apart too).
     */
    private static final double MAX_HOLE_INK = 0.5;

    /**
     * Minimum correlation on the whole ellipse of a hollow head (its core has to reach the
     * minimum grade): the heads touching it in a chord keep it lower than the core (whole
     * notes 0.71 and up, other symbols 0.64 at most on a whole score).
     */
    private static final double MIN_HOLLOW_FULL = 0.65;

    /** Minimum mean darkness on (a sample of) the body of a hollow head, to try a place. */
    private static final double MIN_HOLLOW_INK = 0.35;

    /** Loaded templates, per folder and shape (null when the folder has no such template). */
    private static final Map<String, CrossTemplate> loaded = new HashMap<>();

    /**
     * Whether to use OpenCV (C++ via Bytedeco) for template matching.
     * Set {@code -Daudiveris.crosstemplate.opencv=false} to use the pure-Java #649 path.
     */
    public static final boolean USE_OPENCV = Boolean.parseBoolean(
            System.getProperty("audiveris.crosstemplate.opencv", "true"));

    private static final boolean OPENCV_AVAILABLE = checkOpenCv();

    private static boolean checkOpenCv ()
    {
        if (!USE_OPENCV) {
            return false;
        }

        try {
            try (Mat m = new Mat(1, 1, opencv_core.CV_32FC1)) {
                return !m.empty();
            }
        } catch (Throwable ex) {
            logger.warn("OpenCV unavailable for CrossTemplate, falling back to Java", ex);
            return false;
        }
    }

    //~ Instance fields ----------------------------------------------------------------------------

    /** The template images: cross, then cross on a line if any (or slash). */
    private final List<Image> images;

    /** Shape of the heads found. */
    private final Shape shape;

    //~ Constructors -------------------------------------------------------------------------------

    private CrossTemplate (List<Image> images,
                           Shape shape)
    {
        this.images = images;
        this.shape = shape;
    }

    //~ Methods ------------------------------------------------------------------------------------

    //--------//
    // lookup //
    //--------//
    /**
     * Find the heads (crosses or slashes) of the provided staff.
     *
     * @param staff    the staff
     * @param image    the gray sheet image
     * @param minGrade minimum correlation for a head
     * @param pitches  the pitch positions to look around, ascending
     * @return the heads found (not yet in sig)
     */
    public List<HeadInter> lookup (Staff staff,
                                   ByteProcessor image,
                                   double minGrade,
                                   Set<Integer> pitches)
    {
        final List<HeadInter> heads = new ArrayList<>();
        final int il = staff.getSpecificInterline();
        final List<Scaled> ts = new ArrayList<>();

        for (Image image0 : images) {
            ts.add(image0.scaledFor(il));
        }

        final int h = ts.stream().mapToInt(t -> t.half).max().getAsInt();

        if (pitches.isEmpty()) {
            return heads;
        }

        // Band of the staff, staff lines and ledger rows erased
        final int x0 = staff.getHeaderStop();
        final int x1 = Math.min(
                (int) Math.ceil(staff.getLastLine().getEndPoint(HorizontalSide.RIGHT).getX()),
                image.getWidth() - 1);
        final int top = (int) Math.floor(
                staff.pitchToOrdinate(x0, pitches.iterator().next()) - il) - h;
        final int bot = (int) Math.ceil(
                staff.pitchToOrdinate(x0, ((TreeSet<Integer>) pitches).last()) + il) + h;
        final Band band = new Band(image, staff, x0, x1, top, bot, !isHollow());
        final boolean hollow = isHollow();
        final int pMin = pitches.iterator().next();
        final int pMax = ((TreeSet<Integer>) pitches).last();
        final int xs = x0 + h;
        final int xe = x1 - h;

        // The band rows are set at x0 and clipped to the image, but the scanned ordinates
        // follow the staff over its whole width (a slanted or bent staff, a band cut by the
        // page edge): pad the band to the extreme scanned ordinates, as Band.at() read white
        int yMin = Integer.MAX_VALUE;
        int yMax = Integer.MIN_VALUE;

        for (int x = xs; x < xe; x++) {
            final double a = staff.pitchToOrdinate(x, pMin);
            final double b = staff.pitchToOrdinate(x, pMax);
            yMin = Math.min(yMin, (int) Math.round(Math.min(a, b)) - il / 3);
            yMax = Math.max(yMax, (int) Math.round(Math.max(a, b)) + il / 3);
        }

        final Band.Pad pad = band.padded(h, yMin, yMax);
        final List<Prepared> prepared = new ArrayList<>();
        final int padH = pad.dark.length / pad.stride;

        try (Mat padMat = (OPENCV_AVAILABLE && !hollow) ? pad.toMat(padH) : null) {
            for (Scaled t : ts) {
                prepared.add(new Prepared(t, pad, padMat, padH, hollow));
            }
        }

        final int segCount = (xe > xs)
                ? Math.min(4 * Runtime.getRuntime().availableProcessors(), xe - xs) : 0;
        final List<Segment> segments = (segCount <= 0) ? new ArrayList<>()
                : IntStream.range(0, segCount).parallel().mapToObj(k -> {
                    final int a = xs + (int) (((long) (xe - xs) * k) / segCount);
                    final int b = xs + (int) (((long) (xe - xs) * (k + 1)) / segCount);
                    return scanSegment(pad, prepared, staff, pitches, pMin, pMax, il, minGrade,
                            hollow, a, b);
                }).collect(Collectors.toList());

        // Correlation around every cross pitch row, with each template
        final List<double[]> found = new ArrayList<>(); // x, y, corr, pitch, template
        final double[] best = { 0, 0, 0, 0 }; // corr, notch ink, x, y: for the log line

        for (Segment seg : segments) {
            found.addAll(seg.found);

            if (seg.best[0] > best[0]) {
                System.arraycopy(seg.best, 0, best, 0, best.length);
            }
        }

        // Peaks: best first, none closer than 0.6 interline to a better one
        found.sort(Comparator.comparingDouble((double[] f) -> -f[2]));
        final double win = 0.6 * il;
        final List<double[]> peaks = new ArrayList<>();

        for (double[] f : found) {
            boolean free = true;

            for (double[] k : peaks) {
                if (Math.abs(f[0] - k[0]) <= win && Math.abs(f[1] - k[1]) <= win) {
                    free = false;
                    break;
                }
            }

            if (free) {
                peaks.add(f);
            }
        }

        final Sheet sheet = staff.getSystem().getSheet();
        final StringBuilder scores = new StringBuilder();

        for (double[] f : peaks) {
            int pitch = (int) f[3];
            if (shape != Shape.NOTEHEAD_SLASH && !pitches.isEmpty()) {
                double minDiff = Double.MAX_VALUE;
                for (int p : pitches) {
                    double ord = staff.pitchToOrdinate(f[0], p);
                    double diff = Math.abs(f[1] - ord);
                    if (diff < minDiff) {
                        minDiff = diff;
                        pitch = p;
                    }
                }
            }

            final HeadInter head = ts.get((int) f[4]).createHead(
                    shape,
                    band,
                    (int) f[0],
                    (int) f[1],
                    f[2],
                    staff,
                    (shape == Shape.NOTEHEAD_SLASH) ? 0 : pitch, // A slash has no pitch
                    sheet);

            // A hollow head looked for far from its staff may belong to the next one
            if ((head != null) && isHollow() && (sheet.getStaffManager().getClosestStaff(
                    head.getCenter2D()) != staff)) {
                continue;
            }

            if (head != null) {
                heads.add(head);

                if (isHollow()) {
                    scores.append(String.format(" %.2f/%.2f@%d,%d", f[2], f[5], (int) f[0],
                            (int) f[1]));
                }
            }
        }

        if (scores.length() > 0) {
            logger.info("Staff#{} {} core/whole correlations:{}", staff.getId(), shape, scores);
        }

        logger.info(
                "Staff#{} {} {} heads from template (best correlation {} notch ink {} at {},{},"
                        + " interline {})",
                staff.getId(),
                heads.size(),
                shape,
                String.format("%.2f", best[0]),
                String.format("%.2f", best[1]),
                (int) best[2],
                (int) best[3],
                il);

        return heads;
    }

    //-------------//
    // scanSegment //
    //-------------//
    /**
     * Scan a segment of abscissas for best correlations, in the same order as a single-thread
     * scan would, so that parallel segments can be concatenated in abscissa order.
     */
    private static Segment scanSegment (Band.Pad pad,
                                        List<Prepared> prepared,
                                        Staff staff,
                                        Set<Integer> pitches,
                                        int pMin,
                                        int pMax,
                                        int il,
                                        double minGrade,
                                        boolean hollow,
                                        int from,
                                        int to)
    {
        final List<double[]> found = new ArrayList<>();
        final double[] best = { 0, 0, 0, 0 };

        if (hollow) {
            // Hollow heads: every ordinate of the band, a place first checked on a few pixels
            for (int x = from; x < to; x++) {
                final int yTop = (int) Math.round(staff.pitchToOrdinate(x, pMin)) - il / 3;
                final int yBot = (int) Math.round(staff.pitchToOrdinate(x, pMax)) + il / 3;

                for (int y = yTop; y <= yBot; y++) {
                    for (int i = 0; i < prepared.size(); i++) {
                        final Prepared pr = prepared.get(i);
                        final double notch;

                        if ((pr.bodyInk(pad, x, y) < MIN_HOLLOW_INK)
                                || ((notch = pr.notchInk(pad, x, y)) > MAX_HOLE_INK)) {
                            continue;
                        }

                        final double c = pr.correlation(pad, x, y);

                        if (c > best[0]) {
                            best[0] = c;
                            best[1] = notch;
                            best[2] = x;
                            best[3] = y;
                        }

                        // The whole head too (a natural sign next to a black head can give a core)
                        if (c >= minGrade) {
                            final double fc = pr.fullCorrelation(pad, x, y);

                            if (fc >= MIN_HOLLOW_FULL) {
                                found.add(new double[] { x, y, c, 0, i, fc });
                            }
                        }
                    }
                }
            }
        } else {
            for (int x = from; x < to; x++) {
                for (int p : pitches) {
                    final int yc = (int) Math.round(staff.pitchToOrdinate(x, p));

                    for (int y = yc - il / 3; y <= yc + il / 3; y++) {
                        for (int i = 0; i < prepared.size(); i++) {
                            final Prepared pr = prepared.get(i);
                            final double notch = pr.notchInk(pad, x, y);

                            if (notch > MAX_NOTCH_INK) {
                                continue;
                            }

                            final double c = pr.correlation(pad, x, y);

                            if (c > best[0]) {
                                best[0] = c;
                                best[1] = notch;
                                best[2] = x;
                                best[3] = y;
                            }

                            if (c >= minGrade) {
                                found.add(new double[] { x, y, c, p, i });
                            }
                        }
                    }
                }
            }
        }

        return new Segment(found, best);
    }

    //--------------//
    // crossPitches //
    //--------------//
    /**
     * Pitch positions where the drum set defines a cross motif, ascending.
     *
     * @param lineCount staff line count
     * @return the pitch positions
     */
    public static Set<Integer> crossPitches (int lineCount)
    {
        final Set<Integer> set = new TreeSet<>();
        final Map<Integer, Map<DrumSet.MotifSign, DrumSet.DrumInstrument>> staffSet = DrumSet
                .getInstance().getStaffSet(lineCount);

        if (staffSet != null) {
            for (Map.Entry<Integer, Map<DrumSet.MotifSign, DrumSet.DrumInstrument>> e : staffSet
                    .entrySet()) {
                for (DrumSet.MotifSign ms : e.getValue().keySet()) {
                    if (ms.motif == HeadMotif.cross) {
                        set.add(e.getKey());
                    }
                }
            }
        }

        return set;
    }

    //----------//
    // isHollow //
    //----------//
    private boolean isHollow ()
    {
        return (shape == Shape.WHOLE_NOTE) || (shape == Shape.NOTEHEAD_VOID);
    }

    //---------------//
    // hollowPitches //
    //---------------//
    /**
     * Pitch positions where hollow heads are looked for on a 5-line staff, ascending.
     *
     * @param ledgers how many ledgers above and below the staff
     * @return the pitch positions
     */
    public static Set<Integer> hollowPitches (int ledgers)
    {
        final Set<Integer> set = new TreeSet<>();

        for (int p = -4 - (2 * ledgers); p <= 4 + (2 * ledgers); p++) {
            set.add(p);
        }

        return set;
    }

    //-----------//
    // getLoaded //
    //-----------//
    /**
     * Report the cross or slash template of the provided folder.
     *
     * @param dir   the template folder (empty for none)
     * @param shape NOTEHEAD_CROSS, NOTEHEAD_SLASH, WHOLE_NOTE or NOTEHEAD_VOID
     * @return the template, or null if none
     */
    public static synchronized CrossTemplate getLoaded (String dir,
                                                        Shape shape)
    {
        if ((dir == null) || dir.isBlank()) {
            return null;
        }

        if (!new File(dir).isDirectory()) {
            throw new IllegalStateException("templateDir not found: " + dir);
        }

        final String key = dir + "|" + shape;

        if (!loaded.containsKey(key)) {
            final File folder = new File(dir);
            loaded.put(key, load(name -> {
                final File file = new File(folder, name + ".png");

                try {
                    return file.isFile() ? file.toURI().toURL() : null;
                } catch (Exception ex) {
                    return null;
                }
            }, folder.getAbsolutePath(), shape));
        }

        return loaded.get(key);
    }

    //------------//
    // getDefault //
    //------------//
    /**
     * Report the default template of the shape, shipped with Audiveris (res/templates), used
     * when the book has none: printed whole notes look alike in every book.
     *
     * @param shape WHOLE_NOTE
     * @return the template, or null if none
     */
    public static synchronized CrossTemplate getDefault (Shape shape)
    {
        final String key = "res|" + shape;

        if (!loaded.containsKey(key)) {
            loaded.put(key, load(name -> {
                try {
                    final URL url = UriUtil.toURI(WellKnowns.RES_URI, "templates/" + name + ".png")
                            .toURL();

                    try (InputStream in = url.openStream()) {
                        return url;
                    }
                } catch (Exception ex) {
                    return null;
                }
            }, "res/templates", shape));
        }

        return loaded.get(key);
    }

    //------//
    // load //
    //------//
    /**
     * Load the template images of the shape.
     *
     * @param locate where a template image is, by name (null when none)
     * @param where  the templates location, for the log
     * @param shape  the shape
     * @return the template, or null if its first image is missing
     */
    private static CrossTemplate load (Function<String, URL> locate,
                                       String where,
                                       Shape shape)
    {
        final List<Image> images = new ArrayList<>();
        final String[] names = switch (shape) {
            case NOTEHEAD_SLASH -> new String[] { "slash" };
            case WHOLE_NOTE -> new String[] { "whole", "whole_line" };
            case NOTEHEAD_VOID -> new String[] { "void", "void_line" };
            default -> new String[] { "cross", "cross_line", "cross_ledger" };
        };

        if (locate.apply(names[0]) == null) {
            logger.info("No {} template in {}", names[0], where);
            return null;
        }

        for (String name : names) {
            final URL url = locate.apply(name);

            if (url == null) {
                continue;
            }

            try {
                final BufferedImage ii = ImageIO.read(url);
                final int n = ii.getWidth();
                final float[][] ink = new float[n][n];

                for (int y = 0; y < n; y++) {
                    for (int x = 0; x < n; x++) {
                        ink[y][x] = 1f - (ii.getRaster().getSample(x, y, 0) / 255f);
                    }
                }

                logger.info("Template {} {}x{} from {}", name, n, n, where);
                images.add(new Image(ink, (shape == Shape.WHOLE_NOTE)
                        || (shape == Shape.NOTEHEAD_VOID)));
            } catch (Exception ex) {
                logger.warn("Cannot read {} template in {}", name, where, ex);
                return null;
            }
        }

        return new CrossTemplate(images, shape);
    }

    //~ Inner Classes ------------------------------------------------------------------------------

    //----------//
    // Prepared //
    //----------//
    /** A scaled template with its offsets converted to positions in a padded band. */
    static class Prepared
    {
        final Scaled t;

        final int[] corr, full, notch, body;

        final float[] corrMap, notchMap, bodyMap;

        final int corrRows, corrCols;

        Prepared (Scaled t,
                  Band.Pad pad)
        {
            this(t, pad, null, 0, t.fdx != null);
        }

        Prepared (Scaled t,
                  Band.Pad pad,
                  Mat padMat,
                  int padH,
                  boolean hollow)
        {
            this.t = t;
            corr = pad.offsets(t.dx, t.dy);
            full = (t.fdx == null) ? null : pad.offsets(t.fdx, t.fdy);
            notch = pad.offsets(t.ndx, t.ndy);
            body = pad.offsets(t.idx, t.idy);

            if ((padMat != null) && (padH >= t.n) && (pad.stride >= t.n)) {
                corrRows = padH - t.n + 1;
                corrCols = pad.stride - t.n + 1;
                corrMap = computeCorrelationMap(t, padMat);
                notchMap = (t.ndx.length > 0)
                        ? computeFilterMap(padMat, t.n, t.half, t.ndx, t.ndy, 1) : null;
                bodyMap = (hollow && (t.idx.length > 0))
                        ? computeFilterMap(padMat, t.n, t.half, t.idx, t.idy, 4) : null;
            } else {
                corrRows = 0;
                corrCols = 0;
                corrMap = null;
                notchMap = null;
                bodyMap = null;
            }
        }

        double correlation (Band.Pad pad,
                            int x,
                            int y)
        {
            if (corrMap != null) {
                final int rx = (x - pad.x0) + pad.pad - t.half;
                final int ry = (y - pad.y0) + pad.padTop - t.half;

                if ((rx >= 0) && (ry >= 0) && (rx < corrCols) && (ry < corrRows)) {
                    final float val = corrMap[(ry * corrCols) + rx];
                    return Float.isFinite(val) ? val : 0;
                }

                return 0;
            }

            return t.correlation(pad, x, y, corr);
        }

        double fullCorrelation (Band.Pad pad,
                                int x,
                                int y)
        {
            return t.fullCorrelation(pad, x, y, corr, full);
        }

        double bodyInk (Band.Pad pad,
                        int x,
                        int y)
        {
            if (bodyMap != null) {
                return bodyMap[pad.index(x, y)];
            }

            return t.bodyInk(pad, x, y, body);
        }

        double notchInk (Band.Pad pad,
                         int x,
                         int y)
        {
            if (notchMap != null) {
                return notchMap[pad.index(x, y)];
            }

            return t.notchInk(pad, x, y, notch);
        }

        private static float[] computeCorrelationMap (Scaled t,
                                                      Mat padMat)
        {
            final int n = t.n;
            final int half = t.half;
            final boolean fullSquare = (t.dx.length == (n * n));

            try (Mat templ = new Mat(n, n, opencv_core.CV_32FC1, Scalar.all(0));
                 Mat mask = fullSquare ? new Mat() : new Mat(n, n, opencv_core.CV_8UC1, Scalar.all(0));
                 Mat res = new Mat()) {
                final float[] tBuf = new float[n * n];

                if (fullSquare) {
                    for (int i = 0; i < t.dx.length; i++) {
                        final int idx = ((t.dy[i] + half) * n) + (t.dx[i] + half);
                        tBuf[idx] = (float) t.tc[i];
                    }

                    putFloats(templ, tBuf);
                    opencv_imgproc.matchTemplate(
                            padMat,
                            templ,
                            res,
                            opencv_imgproc.TM_CCOEFF_NORMED);
                } else {
                    final byte[] mBuf = new byte[n * n];

                    for (int i = 0; i < t.dx.length; i++) {
                        final int idx = ((t.dy[i] + half) * n) + (t.dx[i] + half);
                        tBuf[idx] = (float) t.tc[i];
                        mBuf[idx] = 1;
                    }

                    putFloats(templ, tBuf);
                    putBytes(mask, mBuf);
                    opencv_imgproc.matchTemplate(
                            padMat,
                            templ,
                            res,
                            opencv_imgproc.TM_CCOEFF_NORMED,
                            mask);
                }

                return toFloatArray(res);
            }
        }

        private static float[] computeFilterMap (Mat padMat,
                                                 int n,
                                                 int half,
                                                 int[] dx,
                                                 int[] dy,
                                                 int step)
        {
            final int count = (dx.length + step - 1) / step;
            final float weight = 1f / count;
            final float[] kBuf = new float[n * n];

            for (int i = 0; i < dx.length; i += step) {
                kBuf[((dy[i] + half) * n) + (dx[i] + half)] = weight;
            }

            try (Mat kernel = new Mat(n, n, opencv_core.CV_32FC1);
                 Mat res = new Mat();
                 Point anchor = new Point(-1, -1)) {
                putFloats(kernel, kBuf);
                opencv_imgproc.filter2D(
                        padMat,
                        res,
                        opencv_core.CV_32F,
                        kernel,
                        anchor,
                        0,
                        opencv_core.BORDER_CONSTANT);
                return toFloatArray(res);
            }
        }
    }

    private static void putFloats (Mat mat,
                                   float[] data)
    {
        final FloatBuffer buf = mat.createBuffer();
        buf.put(data);
    }

    private static void putBytes (Mat mat,
                                  byte[] data)
    {
        final ByteBuffer buf = mat.createBuffer();
        buf.put(data);
    }

    private static float[] toFloatArray (Mat mat)
    {
        if (!mat.isContinuous()) {
            try (Mat cont = mat.clone()) {
                return toFloatArray(cont);
            }
        }

        final float[] arr = new float[mat.rows() * mat.cols()];
        final FloatBuffer buf = mat.createBuffer();
        buf.get(arr);
        return arr;
    }

    //---------//
    // Segment //
    //---------//
    /** The findings of one abscissa segment: same order as a single-thread scan. */
    private static class Segment
    {
        final List<double[]> found;

        final double[] best;

        Segment (List<double[]> found,
                 double[] best)
        {
            this.found = found;
            this.best = best;
        }
    }

    //------//
    // Band //
    //------//
    /**
     * The darkness of a staff band, horizontal lines (staff lines, ledgers) erased (made white)
     * where white above and below: the same rule as tools/learn_template.py, so that page and
     * template look alike.
     */
    public static class Band
    {
        final int x0, y0, w, hgt;

        final float[][] dark; // [y - y0][x - x0], 0 white .. 1 black

        public Band (ByteProcessor image,
              Staff staff,
              int x0,
              int x1,
              int top,
              int bot)
        {
            this(image, staff, x0, x1, top, bot, true);
        }

        /**
         * @param eraseLines false to keep the lines: a whole note between two staff lines
         *                   touches both, its top and bottom arcs would be erased with them
         */
        public Band (ByteProcessor image,
                     Staff staff,
                     int x0,
                     int x1,
                     int top,
                     int bot,
                     boolean eraseLines)
        {
            // clipped to the image: a staff band can reach past the page edge (empty if outside)
            this.x0 = Math.max(x0, 0);
            this.y0 = Math.max(top, 0);
            this.w = Math.max(0, Math.min(x1, image.getWidth()) - this.x0);
            this.hgt = Math.max(0, Math.min(bot, image.getHeight()) - y0);
            dark = new float[hgt][w];
            final boolean[][] orig = new boolean[hgt][w]; // ink: is it white above and below?
            final boolean[][] line = new boolean[hgt][w]; // dark enough for a line

            for (int y = 0; y < hgt; y++) {
                for (int x = 0; x < w; x++) {
                    final int g = median3(image, x + x0, y + y0);
                    dark[y][x] = 1f - (g / 255f);
                    orig[y][x] = g < INK_GRAY;
                    line[y][x] = g < LINE_GRAY;
                }
            }

            if (!eraseLines) {
                return;
            }

            // Lines: runs of a row at least 1.2 interline long, erased where white above and
            // below (the X strokes crossing a line stay), with the rows next to them
            final int il = staff.getSpecificInterline();
            final int len = (int) Math.round(1.2 * il);
            final int d = Math.max(1, (int) Math.round(il / 5.0));
            final boolean[][] erase = new boolean[hgt][w];

            for (int y = d; y < hgt - d; y++) {
                int x = 0;

                while (x < w) {
                    if (!line[y][x]) {
                        x++;
                        continue;
                    }

                    int e = x;

                    while ((e < w) && line[y][e]) {
                        e++;
                    }

                    if (e - x >= len) {
                        for (int k = x; k < e; k++) {
                            erase[y][k] = !orig[y - d][k] && !orig[y + d][k];
                        }
                    }

                    x = e;
                }
            }

            for (int y = 0; y < hgt; y++) {
                for (int x = 0; x < w; x++) {
                    if (erase[y][x]) {
                        for (int yy = Math.max(0, y - 1); yy <= Math.min(hgt - 1, y + 1); yy++) {
                            dark[yy][x] = 0;
                        }
                    }
                }
            }
        }

        /** Median gray level of the 3x3 neighborhood (scan speckles out). */
        private static int median3 (ByteProcessor image,
                                    int x,
                                    int y)
        {
            final int[] v = new int[9];
            int n = 0;

            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    final int xx = Math.min(Math.max(x + dx, 0), image.getWidth() - 1);
                    final int yy = Math.min(Math.max(y + dy, 0), image.getHeight() - 1);
                    v[n++] = image.get(xx, yy);
                }
            }

            java.util.Arrays.sort(v);

            return v[4];
        }

        /** Darkness at (x, y), 0 outside the band. */
        public double at (int x,
                   int y)
        {
            final int bx = x - x0;
            final int by = y - y0;
            return ((bx >= 0) && (by >= 0) && (bx < w) && (by < hgt)) ? dark[by][bx] : 0;
        }

        /**
         * A copy of the band made white on every side, so that a template offset never leaves
         * the array: the hot loops then read darkness without an explicit bounds check.
         *
         * @param p    padding, at least the largest template half size
         * @param yMin smallest ordinate of a template center (beyond the band if need be)
         * @param yMax largest ordinate of a template center (beyond the band if need be)
         * @return the padded band
         */
        Pad padded (int p,
                    int yMin,
                    int yMax)
        {
            final int padTop = p + Math.max(0, y0 - yMin);
            final int padBot = p + Math.max(0, (yMax + 1) - (y0 + hgt));
            final int st = w + (2 * p);
            final float[] a = new float[(padTop + hgt + padBot) * st];

            for (int y = 0; y < hgt; y++) {
                System.arraycopy(dark[y], 0, a, ((y + padTop) * st) + p, w);
            }

            return new Pad(a, st, p, padTop, x0, y0);
        }

        //----//
        // Pad //
        //----//
        /** The band darkness in a single padded array, indexed from a precomputed offset. */
        static class Pad
        {
            final float[] dark;

            final int stride, pad, padTop, x0, y0;

            Pad (float[] dark,
                 int stride,
                 int pad,
                 int padTop,
                 int x0,
                 int y0)
            {
                this.dark = dark;
                this.stride = stride;
                this.pad = pad;
                this.padTop = padTop;
                this.x0 = x0;
                this.y0 = y0;
            }

            int index (int x,
                       int y)
            {
                return (((y - y0) + padTop) * stride) + ((x - x0) + pad);
            }

            int[] offsets (int[] dx,
                           int[] dy)
            {
                final int[] o = new int[dx.length];

                for (int i = 0; i < dx.length; i++) {
                    o[i] = (dy[i] * stride) + dx[i];
                }

                return o;
            }

            Mat toMat (int rows)
            {
                final Mat mat = new Mat(rows, stride, opencv_core.CV_32FC1);
                putFloats(mat, dark);
                return mat;
            }
        }
    }

    //-------//
    // Image //
    //-------//
    /**
     * One template image: ink (0..1) at INTERLINE, with its scaled versions.
     */
    private static class Image
    {
        final float[][] ink;

        /** Matched within the head ellipse only (a hollow head), else the whole square. */
        final boolean ellipse;

        /** Scaled versions, per staff interline. */
        final Map<Integer, Scaled> scaled = new HashMap<>();

        Image (float[][] ink,
               boolean ellipse)
        {
            this.ink = ink;
            this.ellipse = ellipse;
        }

        synchronized Scaled scaledFor (int il)
        {
            return scaled.computeIfAbsent(
                    il,
                    k -> new Scaled(ink, (double) k / INTERLINE, ellipse));
        }
    }

    //--------//
    // Scaled //
    //--------//
    /**
     * The template at a given staff interline.
     */
    static class Scaled
    {
        final int half;

        final int n;

        /** Template offsets (dx, dy) and centered template values there. */
        final int[] dx, dy;

        final double[] tc;

        final double tNorm;

        /** For a hollow head: offsets and centered values in its whole ellipse, else null. */
        int[] fdx, fdy;

        double[] ftc;

        double ftNorm;

        /** Notch offsets: pixels left white by the template near the center. */
        final int[] ndx, ndy;

        /**
         * Ink offsets: template pixels at least half as dark as its darkest one, head body only
         * (glyph and bounds).
         */
        final int[] idx, idy;

        /** Whole symbol offsets: template pixels at least a tenth as dark as its darkest one. */
        final int[] wdx, wdy;

        Scaled (float[][] ink,
                double s,
                boolean ellipse)
        {
            final int n0 = ink.length;
            final int h0 = n0 / 2;
            half = (int) Math.round(h0 * s);
            n = 2 * half + 1;

            final List<int[]> m = new ArrayList<>();
            final List<Double> v = new ArrayList<>();
            final List<int[]> notch = new ArrayList<>();
            final List<int[]> fore = new ArrayList<>();
            final List<int[]> whole = new ArrayList<>();
            final double r = 0.6 * INTERLINE * s;
            final Map<Integer, Integer> edgeInk = new HashMap<>(); // per row, dark square edges
            float top = 0; // Darkest template pixel: the template is as pale as its page

            for (float[] row : ink) {
                for (float val : row) {
                    top = Math.max(top, val);
                }
            }

            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    // Nearest source pixel
                    final int sx = Math.min(n0 - 1, (int) Math.round((x - half) / s) + h0);
                    final int sy = Math.min(n0 - 1, (int) Math.round((y - half) / s) + h0);

                    if ((sx < 0) || (sy < 0)) {
                        continue;
                    }

                    final double val = ink[sy][sx];
                    m.add(new int[] { x - half, y - half });
                    v.add(val);

                    if ((val < (0.15 * top)) && (Math.hypot(x - half, y - half) <= r)) {
                        notch.add(new int[] { x - half, y - half });
                    }

                    if (val >= (0.5 * top)) {
                        fore.add(new int[] { x - half, y - half });

                        if ((x == 0) || (x == n - 1)) {
                            edgeInk.merge(y - half, 1, Integer::sum);
                        }
                    }

                    if (val >= (0.1 * top)) {
                        whole.add(new int[] { x - half, y - half });
                    }
                }
            }

            // Head body only: drop the rows as thin as a stem (a stem the seeds shared, going
            // up or down from the head, would else enlarge the head and shift its stem anchors)
            final Map<Integer, Integer> perRow = new HashMap<>();
            fore.forEach(a -> perRow.merge(a[1], 1, Integer::sum));
            final int widest = perRow.values().stream().max(Integer::compare).orElse(0);
            final List<int[]> body = new ArrayList<>();

            for (int[] a : fore) {
                if (perRow.get(a[1]) >= (widest / 4.0)) {
                    body.add(a);
                }
            }

            if (ellipse && !body.isEmpty()) {
                // The lines the template holds (rows dark at a square edge: the head never reaches
                // them) are not the head: out of its size, its body (bounds) and its glyph, which
                // stays within its ellipse
                body.removeIf(a -> edgeInk.containsKey(a[1]));
            }

            if (ellipse && !body.isEmpty()) {
                // Only the core of the head (its sides and hole, an ellipse 0.6 of its height):
                // the heads touching it above and below in a chord stay out
                final double ra = body.stream().mapToInt(a -> Math.abs(a[0])).max().getAsInt()
                        + 1.5;
                final double rb = (body.stream().mapToInt(a -> Math.abs(a[1])).max().getAsInt()
                        + 1.5) * 0.6;
                final List<int[]> fm = new ArrayList<>();
                final List<Double> fv = new ArrayList<>();

                for (int i = 0; i < m.size(); i++) {
                    final double ex = m.get(i)[0] / ra;
                    final double ey = (m.get(i)[1] / rb) * 0.6;

                    if ((ex * ex) + (ey * ey) <= 1) {
                        fm.add(m.get(i));
                        fv.add(v.get(i));
                    }
                }

                final double fmean = fv.stream().mapToDouble(d -> d).average().orElse(0);
                fdx = fm.stream().mapToInt(a -> a[0]).toArray();
                fdy = fm.stream().mapToInt(a -> a[1]).toArray();
                ftc = fv.stream().mapToDouble(d -> d - fmean).toArray();
                ftNorm = Math.sqrt(java.util.Arrays.stream(ftc).map(d -> d * d).sum());

                for (int i = m.size() - 1; i >= 0; i--) {
                    final double ex = m.get(i)[0] / ra;
                    final double ey = m.get(i)[1] / rb;

                    if ((ex * ex) + (ey * ey) > 1) {
                        m.remove(i);
                        v.remove(i);
                    }
                }

                // Glyph: the head ellipse, 2 pixels higher for the arcs merged into the lines
                final double hb = (rb / 0.6) + 2;
                whole.removeIf(
                        a -> (((a[0] / ra) * (a[0] / ra)) + ((a[1] / hb) * (a[1] / hb))) > 1);
            }

            final double mean = v.stream().mapToDouble(d -> d).average().orElse(0);
            dx = new int[m.size()];
            dy = new int[m.size()];
            tc = new double[m.size()];
            double norm = 0;

            for (int i = 0; i < m.size(); i++) {
                dx[i] = m.get(i)[0];
                dy[i] = m.get(i)[1];
                tc[i] = v.get(i) - mean;
                norm += tc[i] * tc[i];
            }

            tNorm = Math.sqrt(norm);
            ndx = notch.stream().mapToInt(a -> a[0]).toArray();
            ndy = notch.stream().mapToInt(a -> a[1]).toArray();

            idx = body.stream().mapToInt(a -> a[0]).toArray();
            idy = body.stream().mapToInt(a -> a[1]).toArray();
            wdx = whole.stream().mapToInt(a -> a[0]).toArray();
            wdy = whole.stream().mapToInt(a -> a[1]).toArray();
        }

        /** Normalized correlation of template and band darkness at (x, y). */
        double correlation (Band.Pad pad,
                            int x,
                            int y,
                            int[] off)
        {
            return correlation(pad, pad.index(x, y), off, tc, tNorm);
        }

        /** Normalized correlation on the whole ellipse of a hollow head (core alone else). */
        double fullCorrelation (Band.Pad pad,
                                int x,
                                int y,
                                int[] corrOff,
                                int[] fullOff)
        {
            return (fullOff == null) ? correlation(pad, pad.index(x, y), corrOff, tc, tNorm)
                    : correlation(pad, pad.index(x, y), fullOff, ftc, ftNorm);
        }

        private static double correlation (Band.Pad pad,
                                           int base,
                                           int[] off,
                                           double[] tc,
                                           double tNorm)
        {
            final float[] dark = pad.dark;
            double num = 0;
            double sum = 0;
            double sum2 = 0;

            for (int i = 0; i < off.length; i++) {
                final double v = dark[base + off[i]];
                num += tc[i] * v; // tc is centered
                sum += v;
                sum2 += v * v;
            }

            final double var = sum2 - ((sum * sum) / off.length);

            if (var <= 1e-9) {
                return 0;
            }

            return num / (Math.sqrt(var) * tNorm);
        }

        /** Mean darkness on every 4th pixel of the head body at (x, y). */
        double bodyInk (Band.Pad pad,
                        int x,
                        int y,
                        int[] off)
        {
            if (off.length == 0) {
                return 0;
            }

            final float[] dark = pad.dark;
            final int base = pad.index(x, y);
            double sum = 0;
            int n = 0;

            for (int i = 0; i < off.length; i += 4) {
                sum += dark[base + off[i]];
                n++;
            }

            return sum / n;
        }

        /** Mean darkness in the notches of the X at (x, y). */
        double notchInk (Band.Pad pad,
                         int x,
                         int y,
                         int[] off)
        {
            if (off.length == 0) {
                return 1;
            }

            final float[] dark = pad.dark;
            final int base = pad.index(x, y);
            double sum = 0;

            for (int i = 0; i < off.length; i++) {
                sum += dark[base + off[i]];
            }

            return sum / off.length;
        }

        /**
         * Head at (x, y): bounds of the band ink under the head body, glyph made of the band ink
         * under the whole symbol (so that no stroke end is left to be taken for another symbol).
         */
        HeadInter createHead (Shape shape,
                              Band b,
                              int x,
                              int y,
                              double grade,
                              Staff staff,
                              int pitch,
                              Sheet sheet)
        {
            int xMin = Integer.MAX_VALUE, yMin = Integer.MAX_VALUE;
            int xMax = Integer.MIN_VALUE, yMax = Integer.MIN_VALUE;
            final List<int[]> pts = new ArrayList<>();

            for (int i = 0; i < idx.length; i++) {
                final int px = x + idx[i];
                final int py = y + idy[i];

                if (b.at(px, py) >= INK_DARK) {
                    pts.add(new int[] { px, py });
                    xMin = Math.min(xMin, px);
                    yMin = Math.min(yMin, py);
                    xMax = Math.max(xMax, px);
                    yMax = Math.max(yMax, py);
                }
            }

            if (pts.isEmpty()) {
                return null;
            }

            final Rectangle bounds = new Rectangle(
                    xMin,
                    yMin,
                    xMax - xMin + 1,
                    yMax - yMin + 1);

            // The pitch is read from the ink of the head, not from the template center: a template
            // whose center is a few pixels off its cross (as measured when learned) put crosses
            // on the next pitch up (hi-hat read as crash, crash as splash)
            if (shape != Shape.NOTEHEAD_SLASH) {
                pitch = (int) Math.round(staff.pitchPositionOf(GeoUtil.center2D(bounds)));
            }

            for (int i = 0; i < wdx.length; i++) {
                final int px = x + wdx[i];
                final int py = y + wdy[i];

                if (b.at(px, py) >= LINE_DARK) { // Pale stroke ends too
                    pts.add(new int[] { px, py });
                    xMin = Math.min(xMin, px);
                    yMin = Math.min(yMin, py);
                    xMax = Math.max(xMax, px);
                    yMax = Math.max(yMax, py);
                }
            }

            final ByteProcessor buf = new ByteProcessor(xMax - xMin + 1, yMax - yMin + 1);
            ByteUtil.fill(buf, BACKGROUND);

            for (int[] p : pts) {
                buf.set(p[0] - xMin, p[1] - yMin, 0);
            }

            final RunTable runTable = new RunTableFactory(VERTICAL).createTable(buf);
            final Glyph glyph = sheet.getGlyphIndex().registerOriginal(
                    new Glyph(xMin, yMin, runTable));
            final HeadInter head = new HeadInter(
                    bounds,
                    shape,
                    new HeadInter.Impacts(grade),
                    staff,
                    (double) pitch);
            head.setGlyph(glyph);

            return head;
        }
    }
}
