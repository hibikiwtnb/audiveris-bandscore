//------------------------------------------------------------------------------------------------//
//                                                                                                //
//                                 N o t e H e a d s B u i l d e r                                //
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

import org.audiveris.omr.constant.Constant;
import org.audiveris.omr.constant.ConstantSet;
import org.audiveris.omr.glyph.Glyph;
import org.audiveris.omr.glyph.GlyphGroup;
import org.audiveris.omr.glyph.Glyphs;
import org.audiveris.omr.glyph.Grades;
import org.audiveris.omr.glyph.Shape;
import org.audiveris.omr.glyph.ShapeSet;
import org.audiveris.omr.glyph.ShapeSet.HeadMotif;
import org.audiveris.omr.image.Anchored.Anchor;
import static org.audiveris.omr.image.Anchored.Anchor.LEFT_STEM;
import static org.audiveris.omr.image.Anchored.Anchor.MIDDLE_LEFT;
import static org.audiveris.omr.image.Anchored.Anchor.RIGHT_STEM;
import org.audiveris.omr.image.ChamferDistance;
import org.audiveris.omr.image.DistanceTable;
import org.audiveris.omr.image.PixelDistance;
import org.audiveris.omr.image.Template;
import org.audiveris.omr.image.TemplateFactory;
import org.audiveris.omr.image.TemplateFactory.Catalog;
import org.audiveris.omr.math.GeoOrder;
import org.audiveris.omr.math.GeoPath;
import org.audiveris.omr.math.GeoUtil;
import org.audiveris.omr.math.LineUtil;
import org.audiveris.omr.math.NaturalSpline;
import org.audiveris.omr.math.PointUtil;
import org.audiveris.omr.math.ReversePathIterator;
import org.audiveris.omr.run.Orientation;
import org.audiveris.omr.score.DrumSet;
import org.audiveris.omr.score.DrumSet.DrumInstrument;
import org.audiveris.omr.score.PartCollation;
import org.audiveris.omr.score.PartRef;
import org.audiveris.omr.sheet.Part;
import org.audiveris.omr.sheet.ProcessingSwitch;
import org.audiveris.omr.sheet.Picture;
import org.audiveris.omr.sheet.Scale;
import org.audiveris.omr.sheet.Sheet;
import org.audiveris.omr.sheet.Staff;
import org.audiveris.omr.sheet.SystemInfo;
import org.audiveris.omr.sheet.grid.LineInfo;
import org.audiveris.omr.sheet.header.StaffHeader;
import org.audiveris.omr.sig.GradeImpacts;
import org.audiveris.omr.sig.SIGraph;
import org.audiveris.omr.sig.inter.AbstractBeamInter;
import org.audiveris.omr.sig.inter.AbstractInter;
import org.audiveris.omr.sig.inter.AbstractNoteInter;
import org.audiveris.omr.sig.inter.AbstractVerticalInter;
import org.audiveris.omr.sig.inter.BarConnectorInter;
import org.audiveris.omr.sig.inter.BarlineInter;
import org.audiveris.omr.sig.inter.HeadInter;
import org.audiveris.omr.sig.inter.Inter;
import org.audiveris.omr.sig.inter.InterPairPredicate;
import org.audiveris.omr.sig.inter.Inters;
import org.audiveris.omr.sig.inter.LedgerInter;
import org.audiveris.omr.sig.relation.Exclusion;
import org.audiveris.omr.ui.symbol.MusicFamily;
import org.audiveris.omr.util.Dumping;
import org.audiveris.omr.util.HorizontalSide;
import static org.audiveris.omr.util.HorizontalSide.LEFT;
import static org.audiveris.omr.util.HorizontalSide.RIGHT;
import org.audiveris.omr.util.Navigable;
import org.audiveris.omr.util.StopWatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ij.process.ByteProcessor;

import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;

/**
 * Class <code>NoteHeadsBuilder</code> retrieves the void note heads, the black note heads,
 * the grace notes and the whole notes for a system.
 * <p>
 * It uses a distance matching approach which works well for such symbols that exhibit a fixed
 * shape, with a combination of foreground and background information.
 * <p>
 * We don't need to check each and every location in the system, but only the locations where such
 * head kind is possible:
 * <ul>
 * <li>We can stick to staff lines and ledgers locations.</li>
 * <li>We cannot fully use stems, since at this time we just have vertical seeds and not all stems
 * will contain seeds. However, if a vertical seed exists nearby we can use it to evaluate a head
 * candidate at proper location.</li>
 * <li>We can reasonably skip the locations where a really good beam or a really good bar line has
 * been detected.</li>
 * </ul>
 *
 * @author Hervé Bitteur
 */
public class NoteHeadsBuilder
{
    //~ Static fields/initializers -----------------------------------------------------------------

    private static final Constants constants = new Constants();

    private static final Logger logger = LoggerFactory.getLogger(NoteHeadsBuilder.class);

    private static final double EPSILON = 1E-5;

    /** Shapes of note head competitors. */
    private static final Set<Shape> COMPETING_SHAPES = EnumSet.of(
            Shape.THICK_BARLINE,
            Shape.THIN_BARLINE,
            Shape.THICK_CONNECTOR,
            Shape.THIN_CONNECTOR,
            Shape.BEAM,
            Shape.BEAM_HOOK,
            Shape.BEAM_SMALL,
            Shape.BEAM_HOOK_SMALL,
            Shape.MULTIPLE_REST,
            Shape.TREMOLO_1,
            Shape.TREMOLO_2,
            Shape.TREMOLO_3,
            Shape.VERTICAL_SERIF);

    /** Pitch positions around which slashes are looked for (line 2 to line 4). */
    private static final Set<Integer> SLASH_PITCHES = new TreeSet<>(Arrays.asList(-2, -1, 0, 1, 2));

        /**
     * Shapes handled by template matching.
     * <p>
     * The stem-less heads are deliberately left out: they cost far more heads to the wholes
     * they mistake than they find whole heads.
     */
    private static final Set<Shape> MATCHED_SHAPES = EnumSet.noneOf(Shape.class);

    /**
     * Shapes whose stem is drawn from a tip of the head, so that a stem seed may end short of
     * the head's middle.
     */
    private static final Set<Shape> TIP_STEMMED = EnumSet.of(
            Shape.NOTEHEAD_CROSS,
            Shape.NOTEHEAD_CROSS_VOID);
    static {
        MATCHED_SHAPES.addAll(ShapeSet.HeadsOval);
        MATCHED_SHAPES.addAll(ShapeSet.QuarterHeads);
        MATCHED_SHAPES.addAll(ShapeSet.HalfHeads);
    }

    //~ Instance fields ----------------------------------------------------------------------------

    /** The dedicated system. */
    @Navigable(false)
    private final SystemInfo system;

    /** The related SIG. */
    @Navigable(false)
    private final SIGraph sig;

    /** The related sheet. */
    @Navigable(false)
    private final Sheet sheet;

    /** The sheet scale. */
    @Navigable(false)
    private final Scale scale;

    /** The distance table to use. */
    private final DistanceTable distances;

    /** The head-oriented spots for this system. */
    private final List<Glyph> systemSpots;

    /** Scale-dependent constants. */
    private final Parameters params;

    /** Minimum width of templates. */
    private final int minTemplateWidth;

    /** The <b>properly scaled</b> templates to use, based on <b>current</b> staff. */
    private Catalog catalog;

    /** The competing interpretations for the system. */
    private List<Inter> systemCompetitors;

    /** The forbidden areas around connectors and frozen barlines. */
    private List<Area> systemBarAreas;

    /** The area of every barline, frozen or not, where a keypoint gets no slack. */
    private List<Area> systemBarlineAreas;

    /** The vertical (stem) seeds for the system. */
    private List<Glyph> systemSeeds;

    /** The image used to retrieve underlying glyphs. */
    private ByteProcessor image;

    /** Offsets tried around a given (stem-based) abscissa. */
    private final int[] xOffsets;

    /** All head templates for this sheet. */
    private final EnumSet<Shape> sheetTemplateNotesAll;

    /** All stem head templates for this sheet. */
    private final EnumSet<Shape> sheetTemplateNotesStem;

    /** All hollow head templates for this sheet. */
    private final EnumSet<Shape> sheetTemplateNotesHollow;

    /** Staves flagged as drums by the parts hint, though not printed with a percussion clef. */
    private final Set<Staff> hintedDrumStaves;

    /** Book-made cross template, if any: it then finds the cross heads of drum staves. */
    private final CrossTemplate crossTemplate = CrossTemplate.getLoaded(
            constants.templateDir.getValue(),
            Shape.NOTEHEAD_CROSS);

    /** Book-made slash template, if any: it then finds the slashes of 5-line staves. */
    private final CrossTemplate slashTemplate = CrossTemplate.getLoaded(
            constants.templateDir.getValue(),
            Shape.NOTEHEAD_SLASH);

    /**
     * Hollow head templates: whole note (the book's, else the default one shipped in
     * res/templates), half note head (the book's, if any). They find these heads of 5-line staves
     * on the gray image, instead of the binary matching.
     */
    private final Map<Shape, CrossTemplate> hollowTemplates = new EnumMap<>(Shape.class);

    /** Gray image, when hollow templates are used. */
    private ByteProcessor hollowGray;

    /** Head templates for these staves: the sheet ones plus cross heads. */
    private final EnumSet<Shape> drumTemplateNotesAll;

    private final EnumSet<Shape> drumTemplateNotesStem;

    private final EnumSet<Shape> drumTemplateNotesHollow;

    /** Collector for seed-based heads. */
    private final HeadSeedTally tally;

    /** Max template half width. */
    private final int templateHalf;

    // Debug
    private final Perf seedsPerf = new Perf();

    private final Perf rangePerf = new Perf();

    // Debug: Already dumped the head shapes for a standard staff?
    public Boolean stdDumped;

    // Debug: Already dumped the head shapes per pitch and per kind for a drum staff?
    public final Map<Integer, Map<String, Boolean>> drumDumped;

    //~ Constructors -------------------------------------------------------------------------------

    /**
     * Creates a new <code>NoteHeadsBuilder</code> object.
     *
     * @param system      the system to process
     * @param distances   the distance table
     * @param systemSpots spots detected for this system
     * @param tally       (output) data on seed-head distance
     * @param stdDumped   debug: to avoid repetitive dumps
     * @param drumDumped  debug: to avoid repetitive dumps
     */
    public NoteHeadsBuilder (SystemInfo system,
                             DistanceTable distances,
                             List<Glyph> systemSpots,
                             HeadSeedTally tally,
                             Boolean stdDumped,
                             Map<Integer, Map<String, Boolean>> drumDumped)
    {
        this.system = system;
        this.distances = distances;
        this.systemSpots = systemSpots;
        this.tally = tally;
        this.stdDumped = stdDumped;
        this.drumDumped = drumDumped;

        sig = system.getSig();
        sheet = system.getSheet();
        scale = sheet.getScale();

        sheetTemplateNotesAll = ShapeSet.getTemplateNotesAll(sheet);
        sheetTemplateNotesStem = ShapeSet.getTemplateNotesStem(sheet);
        sheetTemplateNotesHollow = ShapeSet.getTemplateNotesHollow(sheet);

        hintedDrumStaves = getHintedDrumStaves(system);
        drumTemplateNotesAll = withCrosses(sheetTemplateNotesAll, ShapeSet.getTemplateNotesAll(null));
        drumTemplateNotesStem = withCrosses(
                sheetTemplateNotesStem,
                ShapeSet.getTemplateNotesStem(null));
        drumTemplateNotesHollow = withCrosses(
                sheetTemplateNotesHollow,
                ShapeSet.getTemplateNotesHollow(null));

        for (Shape shape : new Shape[] { Shape.WHOLE_NOTE, Shape.NOTEHEAD_VOID }) {
            CrossTemplate t = CrossTemplate.getLoaded(constants.templateDir.getValue(), shape);

            // Whole notes: the default template when the book has none (they look alike)
            if ((t == null) && (shape == Shape.WHOLE_NOTE) && constants.defaultWholeTemplate
                    .isSet()) {
                t = CrossTemplate.getDefault(shape);
            }

            if (t != null) {
                hollowTemplates.put(shape, t);
            }
        }

        if (!hollowTemplates.isEmpty()) {
            hollowGray = sheet.getPicture().getSource(Picture.SourceKey.GRAY);

            if (hollowGray == null) {
                logger.warn("No gray image, hollow head templates not used");
                hollowTemplates.clear();
            }
        }

        params = new Parameters(scale);

        if ((system.getId() == 1) && constants.printParameters.isSet()) {
            new Dumping().dump(params);
        }

        // Compute window in x
        xOffsets = computeXOffsets();

        // Compute a reasonable minTemplateWidth
        minTemplateWidth = computeMinTemplateWidth();
        templateHalf = computeTemplateHalf();
    }

    //~ Methods ------------------------------------------------------------------------------------

    //------------------//
    // aggregateMatches //
    //------------------//
    private List<HeadInter> aggregateMatches (List<HeadInter> heads)
    {
        // Sort heads by decreasing grade, whatever their shape
        Collections.sort(heads, Inters.byReverseGrade);

        // Gather matches per close locations
        // Avoid duplicate locations
        final List<Aggregate> aggregates = new ArrayList<>();

        for (HeadInter head : heads) {
            final Point2D loc = head.getCenter2D();

            // Check among already filtered locations for similar location
            Aggregate aggregate = null;

            for (Aggregate ag : aggregates) {
                double dx = loc.getX() - ag.point.getX();

                if (Math.abs(dx) <= params.maxTemplateDx) {
                    aggregate = ag;

                    break;
                }
            }

            if (aggregate == null) {
                aggregate = new Aggregate();
                aggregates.add(aggregate);
            }

            aggregate.add(head);
        }

        List<HeadInter> filtered = new ArrayList<>();

        for (Aggregate ag : aggregates) {
            filtered.add(ag.getMainInter());
        }

        return filtered;
    }

    //------------//
    // buildHeads //
    //------------//
    /**
     * Retrieve all heads in the system both for standard and small (cue/grace) sizes.
     */
    public void buildHeads ()
    {
        final MusicFamily family = sheet.getStub().getMusicFamily();
        final StopWatch watch = new StopWatch("buildHeads S#" + system.getId());
        systemBarAreas = getSystemBarAreas();
        systemBarlineAreas = getSystemBarlineAreas();
        systemCompetitors = getSystemCompetitors(); // Competitors
        systemSeeds = system.getGroupedGlyphs(GlyphGroup.VERTICAL_SEED); // Vertical seeds
        Collections.sort(systemSeeds, Glyphs.byOrdinate);
        Collections.sort(systemSpots, Glyphs.byOrdinate);
        image = sheet.getPicture().getSource(Picture.SourceKey.BINARY);

        for (Staff staff : system.getStaves()) {
            if (staff.isTablature()) {
                continue;
            }

            logger.debug("Staff #{}", staff.getId());

            // Determine the proper catalog, based on staff scale
            watch.start("Staff #" + staff.getId() + " catalog");
            final int pointSize = staff.getHeadPointSize();
            catalog = TemplateFactory.getInstance().getCatalog(family, pointSize);

            final List<HeadInter> ch = new ArrayList<>(); // Created Heads, for this staff

            // First, process all seed-based heads for the staff
            watch.start("Staff #" + staff.getId() + " seed");
            ch.addAll(processStaff(staff, true));

            // Consider seed-based heads as special competitors for abscissa-based notes
            systemCompetitors.addAll(ch);
            Collections.sort(systemCompetitors, Inters.byOrdinate);

            // Second, process abscissa-based notes for the staff
            watch.start("Staff #" + staff.getId() + " range");
            ch.addAll(processStaff(staff, false));

            // Cross heads of a drum staff, by the book template if any (on the gray image)
            final ByteProcessor gray = ((crossTemplate != null) && isDrumStaff(staff))
                    ? sheet.getPicture().getSource(Picture.SourceKey.GRAY)
                    : null;

            if ((crossTemplate != null) && isDrumStaff(staff) && (gray == null)) {
                logger.warn("No gray image for staff#{}, cross template not used", staff.getId());
            }

            if (gray != null) {
                watch.start("Staff #" + staff.getId() + " crosses");

                for (HeadInter head : crossTemplate.lookup(
                        staff,
                        gray,
                        constants.crossMinGrade.getValue(),
                        CrossTemplate.crossPitches(staff.getLineCount()))) {
                    sig.addVertex(head);
                    ch.add(head);
                    tallyStem(head);
                }
            }

            // Slashes of a 5-line staff, by the book template if any (on the gray image)
            if ((slashTemplate != null) && !isDrumStaff(staff) && (staff.getLineCount() == 5)
                    && !staff.isTablature()) {
                final ByteProcessor g = sheet.getPicture().getSource(Picture.SourceKey.GRAY);

                if (g == null) {
                    logger.warn("No gray image for staff#{}, slash template not used",
                            staff.getId());
                } else {
                    watch.start("Staff #" + staff.getId() + " slashes");

                    for (HeadInter head : slashTemplate.lookup(
                            staff,
                            g,
                            constants.slashMinGrade.getValue(),
                            SLASH_PITCHES)) {
                        sig.addVertex(head);
                        ch.add(head);
                        tallyStem(head);
                    }
                }
            }

            // Hollow heads of a 5-line staff, by the book templates if any (on the gray image)
            for (Map.Entry<Shape, CrossTemplate> e : hollowTemplates.entrySet()) {
                if (!usesHollowTemplate(staff, e.getKey())) {
                    continue;
                }

                watch.start("Staff #" + staff.getId() + " " + e.getKey());

                for (HeadInter head : e.getValue().lookup(
                        staff,
                        hollowGray,
                        constants.hollowMinGrade.getValue(),
                        (staff.getLineCount() == 1) ? new TreeSet<>(Set.of(-1, 0, 1)) // On or by the line
                                : CrossTemplate.hollowPitches(constants.hollowLedgers.getValue()))) {
                    // A head of another shape found by the binary matching on it is the same
                    // symbol misread (a whole note chord read as a half note with a stem)
                    for (Iterator<HeadInter> it = ch.iterator(); it.hasNext();) {
                        final HeadInter other = it.next();

                        if ((other.getShape() != head.getShape()) && head.getBounds().contains(
                                other.getCenter())) {
                            other.remove();
                            it.remove();
                        }
                    }

                    sig.addVertex(head);
                    ch.add(head);
                    tallyStem(head);
                }
            }

            // Remove duplicates for current staff
            Collections.sort(ch, Inters.byFullAbscissa);
            watch.start("Staff #" + staff.getId() + " duplicates");
            final int duplicates = purge(
                    ch,
                    "duplicate",
                    (h1,
                     h2) -> h1.isSameAs(h2),
                    true);

            if (duplicates > 0) {
                logger.debug("Staff#{} {} duplicates", staff.getId(), duplicates);
            }

            // Overlaps for current staff are formalized as exclusions
            watch.start("Staff #" + staff.getId() + " overlaps");
            final int overlaps = purge(
                    ch,
                    "overlap",
                    (h1,
                     h2) -> h1.overlaps(h2),
                    false);

            if (overlaps > 0) {
                logger.debug("Staff#{} {} overlaps", staff.getId(), overlaps);
            }

            // Purge tally of discarded heads
            tally.purgeRemovedHeads();

            for (Inter inter : ch) {
                // Boost head shapes that don't expect stem
                if (ShapeSet.StemLessHeads.contains(inter.getShape())) {
                    inter.increase(getStemLessBoost());
                }

                // Keep created heads in staff
                staff.addNote((AbstractNoteInter) inter);
            }
        }

        // Purge small beams defeated by good heads
        watch.start("Purging beams");
        purgeSmallBeams();

        if (constants.printWatch.isSet()) {
            watch.print();
        }

        logger.debug("S#{} seeds {}", system.getId(), seedsPerf);
        logger.debug("    range {}", rangePerf);
    }

    //-----------//
    // tallyStem //
    //-----------//
    /**
     * Record where the stem seed crossing a template-made head actually is, so that STEMS
     * links stems there (e.g. at the center of a cross), as done for seed-based heads.
     *
     * @param head the head made by a book template
     */
    private void tallyStem (HeadInter head)
    {
        final Rectangle box = head.getBounds();
        final double yc = box.getCenterY();
        final double xc = box.getCenterX();
        final double reach = 0.5 * scale.getInterline();
        Double best = null;

        for (Glyph seed : systemSeeds) {
            final Rectangle sb = seed.getBounds();

            if ((sb.y > yc) || (sb.y + sb.height <= yc)) {
                continue; // Seed does not reach the head center row
            }

            final Point2D top = seed.getStartPoint(Orientation.VERTICAL);
            final Point2D bot = seed.getStopPoint(Orientation.VERTICAL);
            final double x = LineUtil.xAtY(top, bot, yc);

            if ((x < box.x - reach) || (x > box.x + box.width + reach)) {
                continue;
            }

            if ((best == null) || (Math.abs(x - xc) < Math.abs(best - xc))) {
                best = x;
            }
        }

        if (best != null) {
            // Dx is positive if outside head box and negative if inside
            tally.putDx(head, HorizontalSide.LEFT, box.x - best + 0.5);
            tally.putDx(head, HorizontalSide.RIGHT, best + 0.5 - (box.x + box.width - 1));
        }
    }

    //-------------------------//
    // computeMinTemplateWidth //
    //-------------------------//
    /**
     * Report a reasonable minimum template width (to protect against image right limit).
     *
     * @return min template width
     */
    private int computeMinTemplateWidth ()
    {
        return sheet.getScale().getInterline(); // Not too stupid...
    }

    //---------------------//
    // computeTemplateHalf //
    //---------------------//
    private int computeTemplateHalf ()
    {
        return (3 * sheet.getScale().getInterline()) / 2; // Not too stupid...
    }

    //-----------------//
    // computeXOffsets //
    //-----------------//
    /**
     * Compute offsets to be tried around the abscissa of a stem.
     *
     * @return the sequence of offsets in x
     */
    private int[] computeXOffsets ()
    {
        // Use a window as wide as maxStem value, ensure odd value
        int length = sheet.getScale().getMaxStem();

        if ((length % 2) == 0) {
            length++;
        }

        final int[] offsets = new int[length];

        // 0, -1, +1, -2, +2, ...
        for (int i = 0; i < length; i++) {
            if ((i % 2) == 0) {
                offsets[i] = -(i / 2);
            } else {
                offsets[i] = ((i + 1) / 2);
            }
        }

        return offsets;
    }

    //-------------//
    // createInter //
    //-------------//
    /**
     * Try to create the interpretation that corresponds to the match found.
     *
     * @param loc    (valued) location of the match
     * @param anchor position of location WRT shape
     * @param shape  the shape tested
     * @param staff  the related staff
     * @param pitch  the head pitch
     * @return the head inter created, if any
     */
    private HeadInter createInter (PixelDistance loc,
                                   Anchor anchor,
                                   Shape shape,
                                   Staff staff,
                                   double pitch)
    {
        final double distImpact = Template.impactOf(loc.d);
        final GradeImpacts impacts = new HeadInter.Impacts(distImpact);
        final double grade = impacts.getGrade();

        // Is grade acceptable?
        if (grade < AbstractInter.getMinGrade()) {
            return null;
        }

        final Template template = catalog.getTemplate(shape);
        final Rectangle box = template.getSlimBoundsAt(loc.x, loc.y, anchor);

        return new HeadInter(box, shape, impacts, staff, pitch);
    }

    //---------------//
    // dumpShapeList //
    //---------------//
    /**
     * A debugging utility to list which precise template notes are used, per kind
     * (and per pitch when on a drum staff).
     *
     * @param pitch scanner pitch position (null for a non-drum staff)
     * @param kind  template collection kind (all, stem, hollow)
     * @param coll  the collection of template notes
     */
    private void dumpShapeList (Integer pitch,
                                String kind,
                                Collection<Shape> coll)
    {
        if (pitch == null) {
            // A standard non-drum staff
            if (!stdDumped) {
                System.out.println(String.format("Scanner kind: %s", kind));
                for (Shape shape : coll) {
                    System.out.println(String.format("    %s", shape));
                }

                stdDumped = true;
            }
        } else {
            // A pitch line for a drum staff
            Map<String, Boolean> kindMap = drumDumped.get(pitch);
            if (kindMap == null) {
                drumDumped.put(pitch, kindMap = new TreeMap<>());
            }

            final Boolean dumped = kindMap.get(kind);
            if (dumped == null || !dumped) {
                System.out.println(String.format("Scanner pitch: %2d kind: %s", pitch, kind));
                for (Shape shape : coll) {
                    System.out.println(String.format("    %s", shape));
                }

                kindMap.put(kind, true);
            }
        }
    }

    //---------------------//
    // filterSeedConflicts //
    //---------------------//
    /**
     * Check the provided collection of x-based heads with conflicting seed-based heads.
     *
     * @param heads       x-based instances
     * @param competitors all competitors, including seed-based inter instances
     * @return the filtered x-based instances
     */
    private List<HeadInter> filterSeedConflicts (List<HeadInter> heads,
                                                 List<Inter> competitors)
    {
        final List<HeadInter> filtered = new ArrayList<>();

        for (HeadInter inter : heads) {
            if (!overlapSeed(inter, competitors)) {
                filtered.add(inter);
            }
        }

        return filtered;
    }

    //---------------------//
    // getCompetitorsSlice //
    //---------------------//
    /**
     * Retrieve the competitors intersected by the provided horizontal slice.
     *
     * @param area the horizontal slice
     * @return the list of competitors, sorted by abscissa.
     */
    private List<Inter> getCompetitorsSlice (Area area)
    {
        List<Inter> rawComps = Inters.intersectedInters(
                systemCompetitors,
                GeoOrder.BY_ORDINATE,
                area);

        // Keep only the "really good" competitors
        List<Inter> kept = new ArrayList<>();

        for (Inter inter : rawComps) {
            if (inter.isGood()) {
                kept.add(inter);
            }
        }

        // Sort by abscissa for more efficient lookup
        Collections.sort(kept, Inters.byAbscissa);

        return kept;
    }

    //---------//
    // isOnBar //
    //---------//
    /**
     * Report whether a glyph runs along a barline or connector, frozen or not.
     *
     * @param glyph the glyph to check
     * @return true if it meets the area of one
     */
    private boolean isOnBar (Glyph glyph)
    {
        final Rectangle box = glyph.getBounds();

        for (Area area : systemBarlineAreas) {
            if (area.intersects(box)) {
                return true;
            }
        }

        return false;
    }

    //----------------//
    // getGlyphsSlice //
    //----------------//
    /**
     * Retrieve among the collection, the glyphs intersected by the provided horizontal
     * slice.
     *
     * @param glyphs the whole collection of glyph instances
     * @param area   the horizontal slice
     * @return the list of selected glyph instances, sorted by abscissa
     */
    private List<Glyph> getGlyphsSlice (List<Glyph> glyphs,
                                        Area area)
    {
        List<Glyph> slice = new ArrayList<>(Glyphs.intersectedGlyphs(glyphs, area));
        Collections.sort(slice, Glyphs.byAbscissa);

        return slice;
    }

    //-------------------//
    // getLedgerAdapters //
    //-------------------//
    /**
     * Report the sequence of adapters for all ledgers found
     * immediately further from staff from the provided pitch.
     * <p>
     * NOTA: This method is used for 5-line staves, not for 1-line staves.
     *
     * @param staff staff at hand
     * @param pitch pitch of current location (assumed to be odd)
     * @return the proper list of ledger adapters
     */
    private List<LedgerAdapter> getLedgerAdapters (Staff staff,
                                                   final int pitch)
    {
        if (((pitch % 2) == 0) || (Math.abs(pitch) <= 4)) {
            return Collections.emptyList();
        }

        List<LedgerAdapter> list = new ArrayList<>();

        // Check for ledgers
        final int dir = Integer.signum(pitch);
        final int targetPitch = pitch + dir;
        int p = dir * 4;

        for (int i = dir;; i += dir) {
            List<LedgerInter> set = staff.getLedgers(i);

            if ((set == null) || set.isEmpty()) {
                break;
            }

            p += (2 * dir);

            if (p == targetPitch) {
                for (LedgerInter ledger : set) {
                    list.add(new LedgerAdapter(staff, null, ledger.getGlyph()));
                }

                break;
            }
        }

        return list;
    }

    //-------------------//
    // getSystemBarAreas //
    //-------------------//
    private List<Area> getSystemBarAreas ()
    {
        final List<Area> areas = new ArrayList<>();
        final List<Inter> inters = sig.inters(
                inter -> inter.isFrozen() && (inter instanceof BarlineInter
                        || inter instanceof BarConnectorInter));
        Collections.sort(inters, Inters.byOrdinate);

        for (Inter inter : inters) {
            AbstractVerticalInter vertical = (AbstractVerticalInter) inter;
            areas.add(vertical.getArea());
        }

        return areas;
    }

    //-----------------------//
    // getSystemBarlineAreas //
    //-----------------------//
    /**
     * Report the area of every barline, whether or not it is frozen.
     * <p>
     * Used to withhold the stroke slack, not to keep heads off barlines: a barline that is
     * only a candidate has to stay free to lose to a real note.
     *
     * @return the barline areas
     */
    private List<Area> getSystemBarlineAreas ()
    {
        final List<Area> areas = new ArrayList<>();

        for (Inter inter : sig.inters(
                inter -> inter instanceof BarlineInter || inter instanceof BarConnectorInter)) {
            areas.add(((AbstractVerticalInter) inter).getArea());
        }

        return areas;
    }

    //----------------------//
    // getSystemCompetitors //
    //----------------------//
    /**
     * Retrieve the collection of (really good) other interpretations that might compete
     * with head candidates.
     *
     * @return the really good competitors
     */
    private List<Inter> getSystemCompetitors ()
    {
        final List<Inter> comps = sig.inters(inter -> {
            if (!inter.isGood() || !COMPETING_SHAPES.contains(inter.getShape())) {
                return false;
            }

            switch (inter) {
            case AbstractVerticalInter vertical -> {
                // We may have a stem mistaken for a thin barline or a thin connector
                // So, check bar/connector width vs max stem width
                final int width = (int) Math.floor(vertical.getWidth());

                if (width <= scale.getMaxStem()) {
                    return false;
                }
            }
            case AbstractBeamInter beam -> {
                // Keep any beam if part of a beam group with at least one long beam
                return beam.getGroup().hasLongBeam(params.minBeamWidth);
            }
            default -> {}
            }

            return true;
        });

        Collections.sort(comps, Inters.byOrdinate);

        return comps;
    }

    //---------//
    // overlap //
    //---------//
    /**
     * Check whether the provided box overlaps one of the competitors.
     *
     * @param box         template box
     * @param competitors sequence of competitors, sorted by abscissa
     * @return true if overlap was detected
     */
    private boolean overlap (Rectangle2D box,
                             List<Inter> competitors)
    {
        final double xMax = box.getMaxX();

        for (Inter comp : competitors) {
            if (comp instanceof HeadInter) {
                continue;
            }

            if (comp.getArea() != null) {
                if (comp.getArea().intersects(box)) {
                    return true;
                }
            } else {
                Rectangle cBox = comp.getBounds();

                if (cBox.intersects(box)) {
                    return true;
                } else if (cBox.x > xMax) {
                    break;
                }
            }
        }

        return false;
    }

    //-------------//
    // overlapSeed //
    //-------------//
    /**
     * We check overlap with seed-based head and return true only when
     * the overlapping seed-based inter has a rather similar or better grade.
     *
     * @param head        the x-based head to check
     * @param competitors abscissa-sorted slice of competitors, including seed-based heads
     * @return true if real conflict found
     */
    private boolean overlapSeed (Inter head,
                                 List<Inter> competitors)
    {
        final Rectangle box = head.getBounds();
        final double loweredGrade = head.getGrade() * (1 - constants.gradeMargin.getValue());
        final double xMax = box.getMaxX();

        for (Inter comp : competitors) {
            if (!(comp instanceof HeadInter)) {
                continue;
            }

            Rectangle cBox = comp.getBounds();

            if (cBox.intersects(box)) {
                final double iou = GeoUtil.iou(cBox, box);

                if (iou >= constants.minIouHeads.getValue()) {
                    if (comp.getGrade() >= loweredGrade) {
                        return true;
                    }
                }
            } else if (cBox.x > xMax) {
                break;
            }
        }

        return false;
    }

    //--------------//
    // processStaff //
    //--------------//
    /**
     * Retrieve notes along the provided staff.
     * <p>
     * Pay attention to adjust ordinate as precisely as possible in the middle
     * of staff lines or ledger lines.
     *
     * @param staff    the staff to process
     * @param useSeeds should we stick to stem seeds or not?
     * @return the list of created notes
     */
    private List<HeadInter> processStaff (Staff staff,
                                          boolean useSeeds)
    {
        final List<HeadInter> ch = new ArrayList<>(); // Created heads

        // Use all staff lines
        final int lineCount = staff.getLineCount();
        final int minPitch = -lineCount;
        final int maxPitch = +lineCount;

        int pitch = minPitch; // Current pitch
        LineAdapter prevAdapter = null;

        for (LineInfo line : staff.getLines()) {
            LineAdapter adapter = new StaffLineAdapter(staff, line);

            // Look above line?
            ch.addAll(new Scanner(adapter, prevAdapter, -1, pitch++, useSeeds).lookup());

            // Look exactly on line
            ch.addAll(new Scanner(adapter, null, 0, pitch++, useSeeds).lookup());

            // For the last line only, look just below line
            if (pitch == maxPitch) {
                ch.addAll(new Scanner(adapter, null, 1, pitch++, useSeeds).lookup());
            }

            prevAdapter = adapter;
        }

        if (lineCount == 1) {
            // No ledger on a 1-line staff!
            return ch;
        }

        // Use all ledgers, above staff, then below staff
        // For merged grand staff, don't look further than middle ledger (C4)
        final Part part = staff.getPart();

        for (int dir : new int[] { -1, 1 }) {
            // Limitation to last ledger in the specific case of merged grand staff
            boolean lookFurther = true;

            if (part.isMerged()) {
                if (dir > 0 && staff == part.getFirstStaff()) {
                    lookFurther = false;
                } else if (dir < 0 && staff == part.getLastStaff()) {
                    lookFurther = false;
                }
            }

            pitch = dir * 4;

            for (int i = dir;; i += dir) {
                List<LedgerInter> set = staff.getLedgers(i);

                if ((set == null) || set.isEmpty()) {
                    break;
                }

                char c = 'a';
                pitch += (2 * dir);

                for (LedgerInter ledger : set) {
                    String p = "" + c++;
                    Glyph glyph = ledger.getGlyph();
                    LineAdapter adapter = new LedgerAdapter(staff, p, glyph);
                    // Look right on ledger
                    ch.addAll(new Scanner(adapter, null, 0, pitch, useSeeds).lookup());

                    // Look just further from staff
                    if (lookFurther) {
                        int pitch2 = pitch + dir;
                        ch.addAll(new Scanner(adapter, null, dir, pitch2, useSeeds).lookup());
                    }
                }
            }
        }

        return ch;
    }

    //-------//
    // purge //
    //-------//
    /**
     * Purge a list of inters using a predicate on Inter pairs.
     *
     * @param heads    the heads to purge, ordered by abscissa
     * @param op       predicate name (for VIP logging only)
     * @param ipp      the Inter pair predicate to apply
     * @param doRemove if true do remove weaker, if false simply insert exclusion
     * @return the count of inters purged
     */
    private int purge (List<HeadInter> heads,
                       String op,
                       InterPairPredicate ipp,
                       boolean doRemove)
    {
        final List<Inter> removed = new ArrayList<>();

        LeftLoop:
        for (int i = 0, iBreak = heads.size() - 1; i < iBreak; i++) {
            final HeadInter left = heads.get(i);

            if (left.isRemoved()) {
                continue;
            }

            final Rectangle leftBox = left.getBounds();
            final int xMax = (leftBox.x + leftBox.width) - 1;

            for (HeadInter right : heads.subList(i + 1, heads.size())) {
                if (right.isRemoved()) {
                    continue;
                }

                final Rectangle rightBox = right.getBounds();

                if (leftBox.intersects(rightBox)) {
                    if (ipp.test(left, right)) {
                        final HeadInter purged;
                        final double diff = Math.abs(left.getGrade() - right.getGrade());

                        if (diff < EPSILON) {
                            // We try to preserve seed data as much as possible
                            purged = purgedEquals(left, right);
                        } else {
                            // We keep the best one
                            purged = (left.getGrade() < right.getGrade()) ? left : right;
                        }

                        final Inter kept = (purged == left) ? right : left;

                        if (purged.isVip()) {
                            logger.info("VIP purged {} {} {}", purged, op, kept);
                        }

                        removed.add(purged);

                        if (doRemove) {
                            // Do remove
                            purged.remove();

                            if (purged == left) {
                                continue LeftLoop;
                            }
                        } else {
                            // Use exclusion
                            sig.insertExclusion(purged, kept, Exclusion.ExclusionCause.OVERLAP);
                        }
                    }
                } else if (rightBox.x > xMax) {
                    break;
                }
            }
        }

        if (doRemove) {
            heads.removeAll(removed);
        }

        return removed.size();
    }

    //--------------//
    // purgedEquals //
    //--------------//
    /**
     * Select which head to remove among the two provided heads (with equal grade).
     *
     * @param h1 head to check
     * @param h2 head to check
     * @return the head to discard
     */
    private HeadInter purgedEquals (HeadInter h1,
                                    HeadInter h2)
    {
        final Double left1 = tally.getDx(h1, LEFT);
        final Double right1 = tally.getDx(h1, RIGHT);

        if (left1 == null && right1 == null) {
            return h1;
        }

        final Double left2 = tally.getDx(h2, LEFT);
        final Double right2 = tally.getDx(h2, RIGHT);

        if (left2 == null && right2 == null) {
            return h2;
        }

        if (h1.getShape() != h2.getShape()) {
            return h2;
        }

        if (!h1.getBounds().equals(h2.getBounds())) {
            return h2;
        }

        // Here both are valuable for seed information
        // If shape and bounds are identical, replicate seed data into the head to be kept
        if (h1.isGood() && h2.isGood()) {
            if ((left1 == null) && (left2 != null)) {
                tally.putDx(h1, LEFT, left2);
            }

            if (right1 == null && right2 != null) {
                tally.putDx(h1, RIGHT, right2);
            }
        }

        return h2;
    }

    //---------------//
    // purgeOverlaps //
    //---------------//
    private int purgeOverlaps (List<Inter> inters)
    {
        List<Inter> removed = new ArrayList<>();

        LeftLoop:
        for (int i = 0, iBreak = inters.size() - 1; i < iBreak; i++) {
            HeadInter left = (HeadInter) inters.get(i);

            if (left.isRemoved()) {
                continue;
            }

            Rectangle leftBox = left.getBounds();
            int xMax = (leftBox.x + leftBox.width) - 1;

            for (Inter right : inters.subList(i + 1, inters.size())) {
                if (right.isRemoved()) {
                    continue;
                }

                Rectangle rightBox = right.getBounds();

                if (leftBox.intersects(rightBox)) {
                    if (left.overlaps(right)) {
                        if (left.getGrade() < right.getGrade()) {
                            if (left.isVip()) {
                                logger.info("VIP purging {} overlapping {}", left, right);
                            }

                            left.remove();
                            removed.add(left);
                        } else if (left.getGrade() > right.getGrade()) {
                            if (right.isVip()) {
                                logger.info("VIP purging {} overlapping {}", right, left);
                            }

                            right.remove();
                            removed.add(right);
                        }
                    }
                } else if (rightBox.x > xMax) {
                    break;
                }
            }
        }

        inters.removeAll(removed);

        return removed.size();
    }

    //-----------------//
    // purgeSmallBeams //
    //-----------------//
    /**
     * During the BEAMS step, some heads may have been mistaken for small beams to be now
     * purged.
     * <p>
     * Note that the areas of non-small beams were protected against creation of heads.
     */
    private void purgeSmallBeams ()
    {
        final List<Inter> purgedBeams = new ArrayList<>();
        final List<Inter> purgedHeads = new ArrayList<>();
        final List<Inter> heads = sig.inters(HeadInter.class);
        Collections.sort(heads, Inters.byOrdinate);

        final List<Inter> smallBeams = sig.inters(
                inter -> ShapeSet.Beams.contains(inter.getShape()) && inter
                        .getBounds().width < params.minBeamWidth);

        for (Iterator<Inter> itb = smallBeams.iterator(); itb.hasNext();) {
            final Inter iBeam = itb.next();
            sig.computeContextualGrade(iBeam);
            final Area beamArea = iBeam.getArea();
            final double beamGrade = iBeam.getContextualGrade();
            final Rectangle beamBox = iBeam.getBounds();
            final int beamBottom = beamBox.y + beamBox.height - 1;

            for (Iterator<Inter> ith = heads.iterator(); ith.hasNext();) {
                Inter iHead = ith.next();
                final Rectangle headBox = iHead.getBounds();

                if (beamArea.intersects(headBox)) {
                    if (iHead.getGrade() > beamGrade) {
                        iBeam.remove();
                        itb.remove();
                        purgedBeams.add(iBeam);
                        break;
                    } else {
                        iHead.remove();
                        ith.remove();
                        purgedHeads.add(iHead);
                    }
                } else if (headBox.y > beamBottom) {
                    break;
                }
            }
        }

        if (!purgedBeams.isEmpty()) {
            logger.debug("{} {} beams purged", system, purgedBeams.size());
        }

        if (!purgedHeads.isEmpty()) {
            logger.debug("{} {} heads purged", system, purgedHeads.size());
        }
    }

    //-------------//
    // isDrumStaff //
    //-------------//
    /**
     * Report whether heads on this staff are matched against the drum set.
     *
     * @param staff the staff at hand
     * @return true for a percussion staff, or a staff hinted as drums
     */
    private boolean isDrumStaff (Staff staff)
    {
        return staff.isDrum() || hintedDrumStaves.contains(staff);
    }

    //--------------------//
    // usesHollowTemplate //
    //--------------------//
    /**
     * Tell whether the heads of this shape are found on the staff by the book template (gray),
     * rather than by the binary matching: 5-line staves but drums, and one-line staves (whose
     * measure repeat signs the binary matching takes for whole notes).
     */
    private boolean usesHollowTemplate (Staff staff,
                                        Shape shape)
    {
        return hollowTemplates.containsKey(shape) && ((staff.getLineCount() == 1) || (!isDrumStaff(
                staff) && (staff.getLineCount() == 5)));
    }

    //~ Static Methods -----------------------------------------------------------------------------

    //-------------------//
    // getStemHeadShapes //
    //-------------------//
    /**
     * Report the head shapes that get linked to stems: the sheet ones, plus the cross heads
     * when the parts hint flags drums (the cross heads matched on the drum staves).
     *
     * @param sheet the sheet at hand
     * @return the stem head shapes
     */
    public static EnumSet<Shape> getStemHeadShapes (Sheet sheet)
    {
        final EnumSet<Shape> shapes = ShapeSet.getTemplateNotesStem(sheet);
        shapes.add(Shape.NOTEHEAD_SLASH); // Found by a book template only

        if (PartCollation.getHintedDrumStaves() == null) {
            return shapes;
        }

        return withCrosses(shapes, ShapeSet.getTemplateNotesStem(null));
    }

    //------------------//
    // hintedDrumStaves //
    //------------------//
    /**
     * Report the staves of this system that the parts hint flags as drums (for the key
     * signature templates, which skip them).
     *
     * @param system the system at hand
     * @return the flagged staves, perhaps empty
     */
    public static Set<Staff> hintedDrumStaves (SystemInfo system)
    {
        return getHintedDrumStaves(system);
    }

    //---------------------//
    // getHintedDrumStaves //
    //---------------------//
    /**
     * Report the staves of this system that the parts hint flags as drums, and record in
     * each part the hint rank of its first staff.
     * <p>
     * The hint describes a complete system top down: every staff counts, whatever its kind.
     * When staves were missed, the missing ones are put back where the room is (see
     * {@link #staffSlots}), so that each staff found keeps its rank in the hint.
     *
     * @param system the system at hand
     * @return the flagged staves, perhaps empty
     */
    private static Set<Staff> getHintedDrumStaves (SystemInfo system)
    {
        final Set<Staff> set = new HashSet<>();
        final Integer expected = PartCollation.getHintedStaffCount();

        if (expected == null) {
            return set;
        }

        final List<Staff> staves = system.getStaves();
        final int[] slots = staffSlots(system, expected);

        if (slots == null) {
            logger.warn(
                    "System#{}: {} staves vs {} in parts hint, staves not ranked",
                    system.getId(),
                    staves.size(),
                    printedRanks(system).size());

            return set;
        }

        mergeGrandStaves(system, slots);

        // Each part keeps the hint rank of its first staff, for the parts collation
        for (Part part : system.getParts()) {
            final PartRef ref = part.getRef();

            if (ref != null) {
                ref.setHintRank(slots[staves.indexOf(part.getFirstStaff())]);
            }
        }

        final List<Boolean> flags = PartCollation.getHintedDrumStaves();

        if (flags == null) {
            return set;
        }

        for (int i = 0; i < staves.size(); i++) {
            if (flags.get(slots[i]) && !staves.get(i).isDrum()) {
                set.add(staves.get(i));
            }
        }

        return set;
    }

    //------------------//
    // mergeGrandStaves //
    //------------------//
    /**
     * Merge the parts of a system that the parts hint gives to the same grand staff.
     * <p>
     * Without a brace found in front of them (e.g. the bar lines do not go through the whole
     * system), GRID makes a separate part of each staff of a keyboard. Both parts were then
     * mapped to the same hinted logical, and only the upper one was exported.
     *
     * @param system the system at hand
     * @param slots  the hint rank of each staff found
     */
    private static void mergeGrandStaves (SystemInfo system,
                                          int[] slots)
    {
        final List<Integer> owners = PartCollation.getHintedGrandStaves();

        if (owners == null) {
            return;
        }

        final List<Staff> staves = system.getStaves();
        final List<Part> parts = system.getParts();

        for (int i = parts.size() - 2; i >= 0; i--) {
            final Part part = parts.get(i);
            final Part below = parts.get(i + 1);
            final int last = slots[staves.indexOf(part.getLastStaff())];
            final int first = slots[staves.indexOf(below.getFirstStaff())];
            final int owner = owners.get(last);

            if ((owner != -1) && (first == last + 1) && (owners.get(first) == owner)) {
                part.mergeWithBelow(below);
            }
        }
    }

    //------------//
    // staffSlots //
    //------------//
    /**
     * Report the rank, in the hinted complete system, of each staff found in the system.
     * <p>
     * A staff missed by GRID still has its lines printed: when the groups of long lines found
     * between the staves account for all the staves missing, they give the ranks
     * (see {@link #lineSlots}).
     * <p>
     * Otherwise, a 4-line tablature (":tab4") makes no 5-line cluster, GRID never finds it as a staff.
     * Such tablatures are thus left out of the hinted system, the other staves are placed by
     * the room they leave (see {@link #roomSlots}), and the tablature ranks are then skipped.
     * A tablature sits close to its staff, it would not leave the room of a typical staff.
     * <p>
     * An exception of the parts hint for this sheet or system tells the only staves printed:
     * the staves found are then placed among them.
     *
     * @param system   the system at hand
     * @param expected the staff count of the hinted complete system
     * @return the ranks, or null if no consistent placement
     */
    public static int[] staffSlots (SystemInfo system,
                                    int expected)
    {
        // The staves printed in this system, all of them unless the hint has an exception
        final List<Integer> printed = printedRanks(system);
        final int[] seen = lineSlots(system, printed.size());

        if (seen != null) {
            return toRanks(seen, printed);
        }

        final List<Boolean> tab4 = PartCollation.getHintedTab4Staves();
        final int n = system.getStaves().size();

        if ((tab4 == null) || (tab4.size() != expected)) {
            return toRanks(roomSlots(system, printed.size()), printed);
        }

        final List<Integer> others = new ArrayList<>();

        for (int r : printed) {
            if (!tab4.get(r)) {
                others.add(r);
            }
        }

        if (n > others.size()) {
            return toRanks(roomSlots(system, printed.size()), printed);
        }

        return toRanks(roomSlots(system, others.size()), others);
    }

    //--------------//
    // printedRanks //
    //--------------//
    private static List<Integer> printedRanks (SystemInfo system)
    {
        return PartCollation.getPrintedRanks(
                system.getSheet().getStub().getNumber(),
                system.getId());
    }

    //---------//
    // toRanks //
    //---------//
    /**
     * Convert indices in a list of ranks to these ranks.
     *
     * @param slots the indices, modified in place, perhaps null
     * @param ranks the ranks
     * @return the ranks, or null if no indices
     */
    private static int[] toRanks (int[] slots,
                                  List<Integer> ranks)
    {
        if (slots != null) {
            for (int i = 0; i < slots.length; i++) {
                slots[i] = ranks.get(slots[i]);
            }
        }

        return slots;
    }

    //-----------//
    // lineSlots //
    //-----------//
    /**
     * Report the staff ranks from the staves missed between the staves found, as seen in the
     * image: a group of at least 4 long lines (a staff or a tablature, perhaps with broken
     * lines) between two staves found. The staves still missing are put above the first staff
     * or below the last one, where the system start line goes on.
     *
     * @param system   the system at hand
     * @param expected the staff count of the hinted complete system
     * @return the ranks, or null if the groups seen do not account for the staves missing
     */
    private static int[] lineSlots (SystemInfo system,
                                    int expected)
    {
        final List<Staff> staves = system.getStaves();
        final int n = staves.size();

        if ((n >= expected) || (n < 2)) {
            return null;
        }

        final ByteProcessor image = system.getSheet().getPicture().getSource(
                Picture.SourceKey.BINARY);
        final int[] slots = new int[n];
        int shift = 0;

        for (int i = 0; i < n; i++) {
            if (i > 0) {
                shift += missedStaves(image, staves.get(i - 1), staves.get(i));
            }

            slots[i] = i + shift;
        }

        final int rest = expected - n - shift;

        if (rest < 0) {
            return null;
        }

        if (rest > 0) {
            // The other staves were missed above the first staff or below the last one (e.g. a
            // one-line percussion staff at the bottom): on the side where the system start line
            // goes on further
            final Staff first = staves.get(0);
            final Staff last = staves.get(n - 1);
            final int xFirst = first.getAbscissa(LEFT);
            final int xLast = last.getAbscissa(LEFT);
            final double cFirst = (first.getFirstLine().yAt(xFirst) + first.getLastLine().yAt(xFirst)) / 2;
            final double cLast = (last.getFirstLine().yAt(xLast) + last.getLastLine().yAt(xLast)) / 2;
            final double above = startLineReach(image, first, cFirst, -1)
                    - ((first.getLastLine().yAt(xFirst) - first.getFirstLine().yAt(xFirst)) / 2);
            final double below = startLineReach(image, last, cLast, 1)
                    - ((last.getLastLine().yAt(xLast) - last.getFirstLine().yAt(xLast)) / 2);
            final double minRoom = first.getSpecificInterline();

            if (Math.max(above, below) < minRoom) {
                return null;
            }

            if (above > below) {
                for (int i = 0; i < n; i++) {
                    slots[i] += rest;
                }
            }
        }

        logger.info(
                "System#{}: {} staves found for {} in parts hint, lines of the missed ones seen,"
                        + " ranks {}",
                system.getId(),
                n,
                expected,
                Arrays.toString(slots));

        return slots;
    }

    //--------------//
    // missedStaves //
    //--------------//
    /**
     * Count the groups of at least 4 long lines, parallel to the staves, between two staves.
     *
     * @param image the binary image
     * @param above the staff above
     * @param below the staff below
     * @return the count of staves (or tablatures) seen there
     */
    private static int missedStaves (ByteProcessor image,
                                     Staff above,
                                     Staff below)
    {
        final int left = Math.max(above.getAbscissa(LEFT), below.getAbscissa(LEFT));
        final int right = Math.min(above.getAbscissa(RIGHT), below.getAbscissa(RIGHT));
        final int x1 = left + ((right - left) / 10);
        final int x2 = right - ((right - left) / 10);
        final int xMid = (left + right) / 2;
        final int il = Math.max(above.getSpecificInterline(), below.getSpecificInterline());
        final double gap = below.getFirstLine().yAt(xMid) - above.getLastLine().yAt(xMid);
        final double minRatio = constants.minMissedLineRatio.getValue();
        final List<Integer> lines = new ArrayList<>();
        int prev = Integer.MIN_VALUE;

        for (int d = il / 2; d <= gap - (il / 2); d++) {
            int black = 0;
            int count = 0;

            for (int x = x1; x <= x2; x += 2) {
                final double yAbove = above.getLastLine().yAt(x);
                final double yBelow = below.getFirstLine().yAt(x);
                final int y = (int) Math.rint(yAbove + ((yBelow - yAbove) * d / gap));

                if ((y >= 0) && (y < image.getHeight())) {
                    count++;

                    if (image.get(x, y) == 0) {
                        black++;
                    }
                }
            }

            if ((count > 0) && (black >= minRatio * count)) {
                if (d > prev + 1) {
                    lines.add(d);
                }

                prev = d;
            }
        }

        int groups = 0;
        int run = 0;
        Integer last = null;

        for (int d : lines) {
            // A line hidden by the rhythm (slashes, beams) of a tablature leaves a gap of two
            // spacings: staves are further apart than three
            if ((last != null) && (d - last > 3 * il)) {
                if (run >= 4) {
                    groups++;
                }

                run = 0;
            }

            run++;
            last = d;
        }

        if (run >= 4) {
            groups++;
        }

        return groups;
    }

    //-----------//
    // roomSlots //
    //-----------//
    /**
     * Report the rank, in the hinted complete system, of each staff found in the system.
     * <p>
     * As a reader would: with as many staves as expected, ranks are just the order. With fewer,
     * a missed staff leaves room: an unusually large gap between two staves found, or the
     * system start line going on above the first staff or below the last one. Each missing
     * staff is put in the largest room left (a typical staff spacing per staff).
     *
     * @param system   the system at hand
     * @param expected the staff count of the hinted complete system
     * @return the ranks, or null if no consistent placement
     */
    private static int[] roomSlots (SystemInfo system,
                                    int expected)
    {
        final List<Staff> staves = system.getStaves();
        final int n = staves.size();
        final int[] slots = new int[n];

        for (int i = 0; i < n; i++) {
            slots[i] = i;
        }

        if (n == expected) {
            return slots;
        }

        if ((n > expected) || (n < 2)) {
            return null;
        }

        // Staff centers and half heights, at staff left side
        final double[] center = new double[n];
        final double[] half = new double[n];

        for (int i = 0; i < n; i++) {
            final Staff staff = staves.get(i);
            final int x = staff.getAbscissa(HorizontalSide.LEFT);
            final double top = staff.getFirstLine().yAt(x);
            final double bot = staff.getLastLine().yAt(x);
            center[i] = (top + bot) / 2;
            half[i] = (bot - top) / 2;
        }

        final double[] gaps = new double[n - 1];

        for (int i = 0; i < n - 1; i++) {
            gaps[i] = center[i + 1] - center[i];
        }

        final double typical = Arrays.stream(gaps).sorted().toArray()[(n - 1) / 2];

        // Room for missing staves: above the first, between staves, below the last
        final ByteProcessor image = system.getSheet().getPicture().getSource(
                Picture.SourceKey.BINARY);
        final Staff first = staves.get(0);
        final Staff last = staves.get(n - 1);
        final double[] room = new double[n + 1];
        room[0] = startLineReach(image, first, center[0], -1) - half[0];
        room[n] = startLineReach(image, last, center[n - 1], 1) - half[n - 1];

        for (int i = 1; i < n; i++) {
            room[i] = gaps[i - 1] - typical;
        }

        final int[] missing = new int[n + 1];

        for (int k = 0; k < expected - n; k++) {
            int best = 0;

            for (int j = 1; j <= n; j++) {
                if (room[j] > room[best]) {
                    best = j;
                }
            }

            if (room[best] < 0.5 * typical) {
                return null; // No room for the staves missing
            }

            missing[best]++;
            room[best] -= typical;
        }

        int shift = 0;

        for (int i = 0; i < n; i++) {
            shift += missing[i];
            slots[i] = i + shift;
        }

        logger.info(
                "System#{}: {} staves found for {} in parts hint, ranks {}",
                system.getId(),
                n,
                expected,
                Arrays.toString(slots));

        return slots;
    }

    //----------------//
    // startLineReach //
    //----------------//
    /**
     * Report how far the system start line (bracket or start barline, left of the staff)
     * goes from the staff center, upwards (dir -1) or downwards (dir +1).
     *
     * @param image  the binary image
     * @param staff  the first or last staff of the system
     * @param center the staff center ordinate
     * @param dir    -1 for up, +1 for down
     * @return the distance reached from the center, in pixels
     */
    private static double startLineReach (ByteProcessor image,
                                          Staff staff,
                                          double center,
                                          int dir)
    {
        final int il = staff.getSpecificInterline();
        final int left = staff.getAbscissa(HorizontalSide.LEFT);
        final int maxGap = Math.max(2, il / 6);
        int best = 0;

        for (int x = Math.max(0, left - il); x <= Math.min(image.getWidth() - 1, left + il / 2);
                x++) {
            int y = (int) Math.round(center);
            int lastInk = y;
            int gap = 0;

            while ((y > 0) && (y < image.getHeight() - 1) && (gap <= maxGap)) {
                y += dir;

                if (image.get(x, y) == 0) {
                    lastInk = y;
                    gap = 0;
                } else {
                    gap++;
                }
            }

            best = Math.max(best, Math.abs(lastInk - (int) Math.round(center)));
        }

        return best;
    }

    //-------------//
    // withCrosses //
    //-------------//
    /**
     * Report the sheet templates plus the cross head ones.
     *
     * @param sheetShapes the templates allowed by the sheet processing switches
     * @param allShapes   all the templates of this kind
     * @return the sheet templates plus the cross heads of allShapes
     */
    private static EnumSet<Shape> withCrosses (EnumSet<Shape> sheetShapes,
                                               EnumSet<Shape> allShapes)
    {
        final EnumSet<Shape> shapes = sheetShapes.clone();

        for (Shape shape : ShapeSet.HeadsCross) {
            if (allShapes.contains(shape)) {
                shapes.add(shape);
            }
        }

        return shapes;
    }

    //------------//
    // isBookHead //
    //------------//
    /**
     * Report whether the head was found by a book template (slash, or cross when the book
     * has a cross template): its glyph is then the ink of the whole symbol.
     *
     * @param head the head to check
     * @return true if found by a book template
     */
    public static boolean isBookHead (HeadInter head)
    {
        return switch (head.getShape()) {
            case NOTEHEAD_SLASH -> true;
            case NOTEHEAD_CROSS -> CrossTemplate.getLoaded(
                    constants.templateDir.getValue(),
                    Shape.NOTEHEAD_CROSS) != null;
            default -> false;
        };
    }

    //------------------//
    // getStemLessBoost //
    //------------------//
    /**
     * Report the boost value for stem-less heads since they can't expect support from stem.
     *
     * @return the boost value
     */
    public static double getStemLessBoost ()
    {
        return constants.stemLessBoost.getValue();
    }

    //~ Inner classes ------------------------------------------------------------------------------

    //-----------//
    // Aggregate //
    //-----------//
    /**
     * Describes an aggregate of matches around similar locations.
     */
    private static class Aggregate
    {
        Point2D point;

        List<HeadInter> matches = new ArrayList<>();

        public void add (HeadInter head)
        {
            if (point == null) {
                point = head.getCenter2D();
            }

            matches.add(head);
        }

        public HeadInter getMainInter ()
        {
            return matches.get(0);
        }

        @Override
        public String toString ()
        {
            StringBuilder sb = new StringBuilder(getClass().getSimpleName());
            sb.append("{");

            if (point != null) {
                sb.append(" point:").append(PointUtil.toString(point));
            }

            sb.append(" ").append(matches.size()).append(" matches: ");

            for (Inter match : matches) {
                sb.append(match);
            }

            sb.append("}");

            return sb.toString();
        }
    }

    //----------------//
    // getTemplateDir //
    //----------------//
    /**
     * Report the folder of the book's templates.
     *
     * @return the folder, empty for none
     */
    public static String getTemplateDir ()
    {
        return constants.templateDir.getValue();
    }

    //-----------//
    // Constants //
    //-----------//
    private static class Constants
            extends ConstantSet
    {
        private final Constant.String templateDir = new Constant.String(
                "",
                "Folder of the book's symbol templates (cross.png, cross_line.png, slash.png)"
                        + " and drum-set.xml overrides,"
                        + " empty for none");

        private final Constant.Ratio minMissedLineRatio = new Constant.Ratio(
                0.5,
                "Minimum black ratio of a long line between two staves, for a missed staff");

        private final Constant.Ratio crossMinGrade = new Constant.Ratio(
                0.8,
                "Minimum correlation for a cross head found by the book template");

        private final Constant.Ratio slashMinGrade = new Constant.Ratio(
                0.8,
                "Minimum correlation for a slash found by the book template");

        private final Constant.Ratio hollowMinGrade = new Constant.Ratio(
                0.85,
                "Minimum correlation for a hollow head (whole, half) found by the book template");

        private final Constant.Boolean defaultWholeTemplate = new Constant.Boolean(
                true,
                "Should whole notes be found by the default template when the book has none?");

        private final Constant.Integer hollowLedgers = new Constant.Integer(
                "ledgers",
                3,
                "How many ledgers above and below the staff to look for hollow heads by template");

        private final Constant.Boolean dumpTemplateNotes = new Constant.Boolean(
                false,
                "Should we dump the template notes for standard and drum staves?");

        private final Constant.Boolean printWatch = new Constant.Boolean(
                false,
                "Should we print out the stop watch?");

        private final Constant.Boolean printParameters = new Constant.Boolean(
                false,
                "Should we print out the class parameters?");

        private final Constant.Boolean allowAttachments = new Constant.Boolean(
                false,
                "Should we allow staff attachments for created areas?");

        private final Scale.Fraction maxTemplateDx = new Scale.Fraction(
                0.375,
                "Maximum dx between similar template instances");

        private final Scale.Fraction maxClosedDy = new Scale.Fraction(
                0,
                "Extension allowed in y when located on line/ledger");

        private final Scale.Fraction maxOpenDy = new Scale.Fraction(
                0.2,
                "Extension allowed in y when located in space");

        private final Constant.Ratio gradeMargin = new Constant.Ratio(
                0.1,
                "Grade margin to boost seed-based competitors");

        private final Constant.Ratio minIouHeads = new Constant.Ratio(
                0.1,
                "Minimum intersection over union for head overlapping");

        private final Constant.Ratio pitchMargin = new Constant.Ratio(
                0.75,
                "Vertical margin for intercepting stem seed around a target pitch");

        private final Constant.Ratio tipPitchMargin = new Constant.Ratio(
                1.0,
                "Vertical margin for intercepting stem seed around a target pitch, for a head"
                + " whose stem is drawn from a tip");

        private final Constant.Ratio stemLessBoost = new Constant.Ratio(
                0.45, // Upstream: 0.38 until 2023-01, then 0
                "How much do we boost stem-less heads (always isolated)");

        private final Constant.Ratio minInkHeight = new Constant.Ratio(
                0.75,
                "Least of a template's height a head's own ink may stand");

        private final Constant.Ratio crossBoost = new Constant.Ratio(
                0.0, // Was 0.1,
                "How much do we boost cross heads (badly recognized by template matching)");

        private final Scale.Fraction minBeamWidth = new Scale.Fraction(
                2.5,
                "Minimum good beam width to exclude heads");

        private final Scale.Fraction barVerticalMargin = new Scale.Fraction(
                2.0,
                "Vertical margin around frozen barline or connector");

        private final Constant.Ratio minHoleWhiteRatio = new Constant.Ratio(
                0.2,
                "Minimum ratio of hole white pixel to reassign Black to Void");
    }

    //---------------//
    // LedgerAdapter //
    //---------------//
    /**
     * Adapter for Ledger.
     */
    private class LedgerAdapter
            extends LineAdapter
    {
        private final Point2D left;

        private final Point2D right;

        LedgerAdapter (Staff staff,
                       String prefix,
                       Glyph ledger)
        {
            super(staff, prefix);
            left = ledger.getStartPoint(Orientation.HORIZONTAL);
            right = ledger.getStopPoint(Orientation.HORIZONTAL);
        }

        @Override
        public Area getArea (double above,
                             double below)
        {
            Path2D path = new Path2D.Double();
            path.moveTo(left.getX(), left.getY() + above);
            path.lineTo(right.getX(), right.getY() + above);
            path.lineTo(right.getX(), right.getY() + below + 1);
            path.lineTo(left.getX(), left.getY() + below + 1);
            path.closePath();

            return new Area(path);
        }

        @Override
        public int getLeftAbscissa ()
        {
            return (int) Math.ceil(left.getX());
        }

        @Override
        public int getRightAbscissa ()
        {
            return (int) Math.floor(right.getX());
        }

        @Override
        public double yAt (double x)
        {
            return LineUtil.yAtX(left, right, x);
        }

        @Override
        public int yAt (int x)
        {
            return (int) Math.rint(yAt((double) x));
        }
    }

    //-------------//
    // LineAdapter //
    //-------------//
    /**
     * Such adapter is needed to interact with staff LineInfo or ledger glyph line in a
     * consistent way.
     */
    private abstract static class LineAdapter
    {
        private final Staff staff;

        private final String prefix;

        LineAdapter (Staff staff,
                     String prefix)
        {
            this.staff = staff;
            this.prefix = prefix;
        }

        /**
         * Report the competitors lookup area, according to limits above
         * and below, defined as ordinate shifts relative to the reference line.
         *
         * @param above offset (positive or negative) from line to top limit.
         * @param below offset (positive or negative) from line to bottom limit.
         */
        public abstract Area getArea (double above,
                                      double below);

        /** Report the abscissa at beginning of line. */
        public abstract int getLeftAbscissa ();

        /** Needed to allow various attachments on the same staff. */
        public String getPrefix ()
        {
            return prefix;
        }

        /** Report the abscissa at end of line. */
        public abstract int getRightAbscissa ();

        public Staff getStaff ()
        {
            return staff;
        }

        /** Report the precise ordinate at provided precise abscissa. */
        public abstract double yAt (double x);

        /** Report the ordinate at provided abscissa. */
        public abstract int yAt (int x);
    }

    //------------//
    // Parameters //
    //------------//
    /**
     * Class <code>Parameters</code> gathers all pre-scaled constants.
     */
    private static class Parameters
    {
        final double maxDistanceLow;

        final double reallyBadDistance;

        final int maxTemplateDx;

        final int maxClosedDy;

        final int maxOpenDy;

        final int minBeamWidth;

        final double vBarMargin;

        /**
         * Creates a new Parameters object.
         *
         * @param scale the scaling factor
         */
        Parameters (Scale scale)
        {
            maxDistanceLow = Template.maxDistanceLow();
            reallyBadDistance = Template.reallyBadDistance();

            maxTemplateDx = scale.toPixels(constants.maxTemplateDx);
            maxClosedDy = Math.max(1, scale.toPixels(constants.maxClosedDy));
            maxOpenDy = Math.max(1, scale.toPixels(constants.maxOpenDy));
            minBeamWidth = scale.toPixels(constants.minBeamWidth);

            vBarMargin = scale.toPixelsDouble(constants.barVerticalMargin);
        }
    }

    //------//
    // Perf //
    //------//
    /**
     * DEBUG: this class is meant to precisely measure behavior of heads retrieval.
     */
    private static class Perf
    {
        int bars;

        int overlaps;

        int evals;

        int abandons;

        @Override
        public String toString ()
        {
            return String.format(
                    "%7d bars, %7d overlaps, %7d evals, %7d abandons",
                    bars,
                    overlaps,
                    evals,
                    abandons);
        }
    }

    //---------//
    // Scanner //
    //---------//
    /**
     * Head scanner dedicated to a staff line or ledger.
     */
    private class Scanner
    {
        private final int interline;

        private final LineAdapter line;

        private final LineAdapter line2;

        private final int dir;

        private final int pitch;

        private final boolean useSeeds;

        private final Area competitorsArea;

        private final Area seedsArea;

        /** Area for stem seeds of the heads whose stem is drawn from a tip. */
        private final Area tipSeedsArea;

        private final List<Inter> competitors;

        private final List<Area> barAreas;

        /** Every barline near this line, where no keypoint gets its slack. */
        private final List<Area> barlineAreas;

        private final List<LedgerAdapter> ledgers;

        private List<HeadInter> heads = new ArrayList<>();

        private final boolean isOpen;

        /** Offsets tried around a given ordinate. */
        private final int[] yOffsets;

        /** Shapes relevant only for the scanner line. */
        private final EnumSet<Shape> scannerTemplateNotesAll;

        private final EnumSet<Shape> scannerTemplateNotesHollow;

        private final EnumSet<Shape> scannerTemplateNotesStem;

        /**
         * Create a Scanner.
         *
         * @param line     adapter to the main line
         * @param line2    adapter to secondary line, if any, otherwise null
         * @param dir      direction WRT main line (-1, 0, +1)
         * @param pitch    pitch position value
         * @param useSeeds true for seed-based notes, false for x-based notes
         */
        Scanner (LineAdapter line,
                 LineAdapter line2,
                 int dir,
                 int pitch,
                 boolean useSeeds)
        {
            this.line = line;
            this.line2 = line2;
            this.dir = dir;
            this.pitch = pitch;
            this.useSeeds = useSeeds;

            final Staff staff = line.getStaff();

            // Open line (in staff space) or closed line (on staff line/ledger)?
            isOpen = ((pitch % 2) != 0) //
                    && ((line2 == null) || (Math.abs(pitch) == staff.getLineCount()));
            yOffsets = computeYOffsets();

            interline = staff.getSpecificInterline();
            ledgers = getLedgerAdapters(staff, pitch);

            {
                // Horizontal slice to detect stem seeds
                final double ratio = constants.pitchMargin.getValue();
                final double above = ((interline * (dir - ratio)) / 2);
                final double below = ((interline * (dir + ratio)) / 2);
                seedsArea = line.getArea(above, below);
            }

            {
                final double ratio = constants.tipPitchMargin.getValue();
                final double above = ((interline * (dir - ratio)) / 2);
                final double below = ((interline * (dir + ratio)) / 2);
                tipSeedsArea = line.getArea(above, below);
            }

            {
                // Horizontal slice to detect competitors
                final double ratio = HeadInter.getShrinkVertRatio();
                final double above = ((interline * (dir - ratio)) / 2);
                final double below = ((interline * (dir + ratio)) / 2);
                competitorsArea = line.getArea(above, below);
            }

            {
                // Horizontal slice to detect bars/connectors
                final double above = ((interline * dir) / 2.0) - params.vBarMargin;
                final double below = ((interline * dir) / 2.0) + params.vBarMargin;
                Area barsArea = line.getArea(above, below);
                barAreas = getBarAreas(barsArea);
                barlineAreas = getBarlineAreas(barsArea);
            }

            if (constants.allowAttachments.isSet()) {
                staff.addAttachment(line.getPrefix() + "#s" + pitch, seedsArea);
                staff.addAttachment(line.getPrefix() + "#c" + pitch, competitorsArea);
            }

            competitors = getCompetitorsSlice(competitorsArea);

            // Determine shapes relevant for this scanner pitch value.
            final EnumSet<Shape> scannerShapes = buildShapeList();

            // Cross heads only on the staves hinted as drums (unless switched on for the sheet),
            // and not there either when the book template finds them
            final boolean hinted = hintedDrumStaves.contains(line.getStaff())
                    && (crossTemplate == null);

            scannerTemplateNotesAll = scannerShapes.clone();
            scannerTemplateNotesAll.retainAll(hinted ? drumTemplateNotesAll : sheetTemplateNotesAll);

            scannerTemplateNotesStem = scannerShapes.clone();
            scannerTemplateNotesStem.retainAll(
                    hinted ? drumTemplateNotesStem : sheetTemplateNotesStem);

            scannerTemplateNotesHollow = scannerShapes.clone();
            scannerTemplateNotesHollow.retainAll(
                    hinted ? drumTemplateNotesHollow : sheetTemplateNotesHollow);

            // Hollow heads found by the book templates are not looked for here
            for (Shape shape : hollowTemplates.keySet()) {
                if (usesHollowTemplate(line.getStaff(), shape)) {
                    scannerTemplateNotesAll.remove(shape);
                    scannerTemplateNotesStem.remove(shape);
                    scannerTemplateNotesHollow.remove(shape);
                }
            }

            if (constants.dumpTemplateNotes.isSet()) {
                if (!isDrumStaff(line.getStaff())) {
                    dumpShapeList(null, "all", scannerTemplateNotesAll);
                    dumpShapeList(null, "stem", scannerTemplateNotesStem);
                    dumpShapeList(null, "hollow", scannerTemplateNotesHollow);
                } else {
                    dumpShapeList(pitch, "all", scannerTemplateNotesAll);
                    dumpShapeList(pitch, "stem", scannerTemplateNotesStem);
                    dumpShapeList(pitch, "hollow", scannerTemplateNotesHollow);
                }
            }
        }

        //-------------//
        // barInvolved //
        //-------------//
        /**
         * Check whether the provided rectangle would intersect area of frozen
         * barline/connector.
         *
         * @param rect provided rectangle
         * @return true if area hit
         */
        private boolean barInvolved (Rectangle rect)
        {
            for (Area a : barAreas) {
                if (a.intersects(rect)) {
                    return true;
                }
            }

            return false;
        }

        //-------------//
        // onABarline  //
        //-------------//
        /**
         * Check whether the provided rectangle sits on a barline of any kind.
         *
         * @param rect provided rectangle
         * @return true if a barline is drawn there
         */
        private boolean onABarline (Rectangle rect)
        {
            for (Area a : barlineAreas) {
                if (a.intersects(rect)) {
                    return true;
                }
            }

            return false;
        }

        //----------------//
        // buildShapeList //
        //----------------//
        /**
         * Build the set of possible shapes for the staff and pitch at hand.
         *
         * @return the set of shapes to try
         */
        private EnumSet<Shape> buildShapeList ()
        {
            final Staff staff = line.getStaff();

            if (!isDrumStaff(staff) && !isUnpitched(staff)) {
                return sheetTemplateNotesAll;
            }

            // Here below, we are dealing with a drum staff
            final EnumSet<Shape> allShapes = EnumSet.noneOf(Shape.class);
            final DrumSet drumSet = DrumSet.getInstance();
            final int lineCount = staff.getLineCount();
            final Map<Integer, Map<DrumSet.MotifSign, DrumInstrument>> staffSet = drumSet
                    .getStaffSet(lineCount);

            if (staffSet == null) {
                logger.warn("No DrumSet defined for staff size {}", lineCount);
            } else {
                final Map<DrumSet.MotifSign, DrumInstrument> msMap = staffSet.get(pitch);

                if (msMap == null) {
                    return allShapes; // Nothing on this pitch value
                }

                for (DrumInstrument inst : msMap.values()) {
                    if (inst != null) {
                        // Motif + Sign (not used at template time)
                        final HeadMotif motif = inst.headMotif;
                        final List<Shape> shapes = ShapeSet.getMotifSet(motif);
                        allShapes.addAll(shapes);
                    }
                }

                // Here we limit template matching to realistic shapes
                allShapes.retainAll(MATCHED_SHAPES);
            }

            return allShapes;
        }

        //-------------//
        // isUnpitched //
        //-------------//
        /**
         * Report whether a staff is to be read as unpitched, so that its head templates
         * are limited to the motifs the drum set lists for each pitch.
         * <p>
         * {@link Staff#isDrum()} answers from a PERCUSSION_CLEF and a great many drum
         * charts print none, opening straight onto the time signature. Setting
         * {@code drumNotation} stands in for the clef that was never printed; a staff
         * whose clef was read and is not a percussion clef stays pitched.
         * <p>
         * Asked here rather than inside {@code isDrum()}, which {@code ClefBuilder}
         * consults while it is still choosing which clef shapes to look for: a true
         * answer there would narrow the candidates to PERCUSSION_CLEF alone, and a
         * melodic staff beside the drum one would never find its own clef.
         *
         * @param staff the staff to test
         * @return true if its heads are to be looked up in the drum set
         */
        private boolean isUnpitched (Staff staff)
        {
            if (staff.isDrum()) {
                return true;
            }

            final StaffHeader header = staff.getHeader();

            if ((header != null) && (header.clef != null)) {
                return false;
            }

            return staff.getSystem().getSheet().getStub().getProcessingSwitches()
                    .getValue(ProcessingSwitch.drumNotation);
        }

        //-----------------//
        // computeYOffsets //
        //-----------------//
        /**
         * Report the ordinate offsets to try around the starting ordinate.
         *
         * @return ordinate offsets
         */
        private int[] computeYOffsets ()
        {
            if (isOpen) { // InSpace
                final int[] offsets = new int[1 + params.maxOpenDy];

                for (int i = 0; i < offsets.length; i++) {
                    // According to 'dir' sign:
                    // 0, +1, -1, +2, +3, +4, +5 ... (for dir == +1)
                    // 0, -1, +1, -2, -3, -4, -5 ... (for dir == -1)
                    switch (i) {
                        case 0 -> {
                            offsets[0] = 0;
                        }

                        case 1 -> {
                            offsets[1] = dir;
                        }

                        case 2 -> {
                            offsets[2] = -dir;
                        }

                        default -> {
                            offsets[i] = dir * (i - 1);
                        }
                    }
                }

                return offsets;
            } else { // OnLine
                final int[] offsets = new int[1 + params.maxClosedDy];

                // 0, -1, +1, -2, +2, ...
                for (int i = 0; i < offsets.length; i++) {
                    if ((i % 2) == 0) {
                        offsets[i] = i / 2;
                    } else {
                        offsets[i] = -((i + 1) / 2);
                    }
                }

                return offsets;
            }
        }

        //------//
        // eval //
        //------//
        /**
         * Evaluate shape template when applied at provided anchor location.
         *
         * @param shape  shape to evaluate
         * @param x      pivot abscissa
         * @param y      pivot ordinate
         * @param anchor find of pivot WRT template
         * @return measured distance
         */
        private PixelDistance eval (Shape shape,
                                    int x,
                                    int y,
                                    Anchor anchor)
        {
            final Template template = catalog.getTemplate(shape);
            final Rectangle slimBox = template.getSlimBoundsAt(x, y, anchor);

            // Skip if frozen barline/connector is too close
            if (barInvolved(slimBox)) {
                if (useSeeds) {
                    seedsPerf.bars++;
                } else {
                    rangePerf.bars++;
                }

                return null;
            }

            // Skip if location already used by really good object (beam, etc)
            if (overlap(slimBox, competitors)) {
                if (useSeeds) {
                    seedsPerf.overlaps++;
                } else {
                    rangePerf.overlaps++;
                }

                return null;
            }

            // No slack on a barline: its ink reads as a stem, and the digits of the time
            // signature beside it then read as the heads hanging off it.
            final boolean loose = useSeeds && !onABarline(slimBox);

            // Then try (all variants for) the shape and keep the best dist
            double dist = template.evaluate(x, y, anchor, distances, loose);

            // Trick to boost cross heads
            if (shape == Shape.NOTEHEAD_CROSS) {
                dist *= (1 - constants.crossBoost.getValue());
            }

            if (useSeeds) {
                seedsPerf.evals++;
            } else {
                rangePerf.evals++;
            }

            return new PixelDistance(x, y, dist);
        }

        //-----------------//
        // evalBlackAsVoid //
        //-----------------//
        /**
         * Evaluate the provided location (of a black candidate) for white pixels
         * expected in the hole part of a void candidate.
         *
         * @param x      pivot abscissa
         * @param y      pivot ordinate
         * @param anchor precise anchor
         * @return either NOTEHEAD_VOID (positive test) or null (negative test)
         */
        private Shape evalBlackAsVoid (int x,
                                       int y,
                                       Anchor anchor)
        {
            final Template template = catalog.getTemplate(Shape.NOTEHEAD_VOID);
            final double holeWhiteRatio = template.evaluateHole(x, y, anchor, distances);

            if (holeWhiteRatio >= constants.minHoleWhiteRatio.getValue()) {
                return Shape.NOTEHEAD_VOID;
            } else {
                return null;
            }
        }

        //-------------//
        // getBarAreas //
        //-------------//
        /**
         * Build the list of areas around connectors and frozen barlines.
         *
         * @return the bar-centered areas
         */
        private List<Area> getBarAreas (Area area)
        {
            List<Area> kept = new ArrayList<>();
            for (Area r : systemBarAreas) {
                if (area.intersects(r.getBounds())) {
                    kept.add(r);
                }
            }
            return kept;
        }

        //-----------------//
        // getBarlineAreas //
        //-----------------//
        /**
         * Build the list of areas around barlines of any kind.
         *
         * @return the barline-centered areas
         */
        private List<Area> getBarlineAreas (Area area)
        {
            List<Area> kept = new ArrayList<>();
            for (Area r : systemBarlineAreas) {
                if (area.intersects(r.getBounds())) {
                    kept.add(r);
                }
            }
            return kept;
        }

        //---------------------------//
        // getRelevantBlackAbscissae //
        //---------------------------//
        /**
         * Select the x values that are intersected by head spots and thus could
         * correspond to black heads.
         *
         * @param scanLeft  range starting abscissa
         * @param scanRight range stopping abscissa
         * @return an array of boolean 's, telling which x values are relevant
         */
        private boolean[] getRelevantBlackAbscissae (int scanLeft,
                                                     int scanRight)
        {
            List<Glyph> spots = getGlyphsSlice(systemSpots, competitorsArea);
            boolean[] relevants = new boolean[scanRight - scanLeft + 1];
            int maxNoteWidth = interline; // Rough value is sufficient

            for (Glyph spot : spots) {
                Rectangle spotBox = spot.getBounds();
                spotBox.grow(maxNoteWidth, 0);

                for (int x = spotBox.x; x < (spotBox.x + spotBox.width); x++) {
                    int ix = x - scanLeft;

                    if ((ix >= 0) && (ix < relevants.length)) {
                        relevants[ix] = true;
                    }
                }
            }

            return relevants;
        }

        //------------------------//
        // getTheoreticalOrdinate //
        //------------------------//
        /**
         * Determine the theoretical ordinate.
         * <p>
         * Method used for both 1-line staves and 5-line staves.
         *
         * @param x current abscissa value
         * @return the most probable ordinate value
         */
        private int getTheoreticalOrdinate (int x)
        {
            final int lineCount = line.getStaff().getLineCount();

            // Determine lines config according to ledgers if outside staff
            final boolean isOutside = Math.abs(pitch) >= lineCount;

            if (isOutside) {
                if ((pitch % 2) == 0) {
                    return line.yAt(x);
                } else {
                    // Both are present only if a further ledger exists in abscissa
                    //TODO: refine using width of template?
                    if (Math.abs(pitch) > lineCount) {
                        for (LedgerAdapter ledger : ledgers) {
                            if ((x >= ledger.getLeftAbscissa()) && (x <= ledger
                                    .getRightAbscissa())) {
                                return (int) Math.rint(
                                        (line.yAt((double) x) + ledger.yAt((double) x)) / 2);
                            }
                        }
                    }

                    if (pitch > 0) {
                        return (int) Math.rint(line.yAt((double) x) + (interline / 2d));
                    } else {
                        // Bottom is always present
                        return (int) Math.rint(line.yAt((double) x) - (interline / 2d));
                    }
                }
            } else if (line2 != null) {
                return (int) Math.rint((line.yAt((double) x) + line2.yAt((double) x)) / 2d);
            } else {
                return line.yAt(x);
            }
        }

        //----------------//
        // fillsItsShape  //
        //----------------//
        /**
         * Report whether the ink a head was built from is as tall as the template that found it.
         * <p>
         * A template's distance and the glyph's own bounds part company where the match is on
         * something else: a numeral, a fragment, the end of a stroke. Head ink is erased before
         * the symbol step, so whatever that ink really belonged to is gone with it.
         *
         * @param head     the head just built
         * @param template the template that found it
         * @return true if its ink fills the template's height
         */
        private boolean fillsItsShape (HeadInter head,
                                       Template template)
        {
            final int drawn = head.getBounds().height;
            final int expected = template.getSlimBounds().height;

            return drawn >= expected * constants.minInkHeight.getValue();
        }

        //--------------------//
        // isWeakStemLessHead //
        //--------------------//
        /**
         * Check whether the candidate head is a stemless shape with too low grade.
         * <p>
         * These heads can't expect support for stem nearby, so we can discard weak candidates now.
         *
         * @param shape head shape
         * @param loc   pixel distance
         * @return true if candidate can be discarded
         */
        private boolean isWeakStemLessHead (Shape shape,
                                            PixelDistance loc)
        {
            if (!ShapeSet.StemLessHeads.contains(shape)) {
                return false;
            }

            // Compute final grade
            double grade = new HeadInter.Impacts(Template.impactOf(loc.d)).getGrade();
            grade = AbstractInter.increaseGrade(grade, getStemLessBoost());

            return grade < Grades.minContextualGrade;
        }

        //--------//
        // lookup //
        //--------//
        public List<HeadInter> lookup ()
        {
            return useSeeds ? lookupSeeds() : lookupRange();
        }

        //-------------//
        // lookupRange //
        //-------------//
        /**
         * Try every relevant abscissa in the provided range of the line.
         * <p>
         * For a staff line, if all abscissae in range were checked, then the cost of lookupRange()
         * would be about 3 times the cost of lookupSeed().
         * Hence, to limit the number of abscissa values to browse for black heads, we first check
         * with head spots.
         * Void heads however can exist without detected head spots.
         * <p>
         * We simply use the sheet distances table to check whether there is some foreground in
         * the next template space and, if not, we just skip the template width range.
         * <p>
         * Regarding the template shapes, it would be tempting to restrain range browsing to
         * stem-less shapes (wholes & cue wholes).
         * However we cannot skip the check for stem-based shapes because some stems are so poor
         * that we don't have stem seeds of proper length for them, and range browsing is then the
         * only way to reach heads with such poor stems.
         *
         * @return the head inters created
         */
        private List<HeadInter> lookupRange ()
        {
            // Abscissa range for scan
            final int scanLeft = Math.max(line.getLeftAbscissa(), line.getStaff().getHeaderStop());
            final int scanRight = line.getRightAbscissa() - minTemplateWidth;
            if (scanRight < scanLeft) {
                return heads;
            }

            // Use the head spots to limit the abscissae to be checked for all heads
            final boolean[] blackRelevants = getRelevantBlackAbscissae(scanLeft, scanRight);

            // Scan from left to right
            for (int x0 = scanLeft; x0 <= scanRight; x0++) {
                final int y0 = getTheoreticalOrdinate(x0);

                // Safety check
                // Make sure there is some foreground within template reach
                if ((x0 + templateHalf >= distances.getWidth()) //
                        || (y0 < 0) || (y0 >= distances.getHeight()) //
                        || (distances.getValue(x0 + templateHalf, y0)
                                / ChamferDistance.DEFAULT_NORMALIZER > templateHalf)) {
                    x0 += 2 * templateHalf - 1;
                    continue;
                }

                // Shapes to try depend on whether location belongs to a black spot
                final EnumSet<Shape> shapeSet = blackRelevants[x0 - scanLeft]
                        ? scannerTemplateNotesAll
                        : scannerTemplateNotesHollow;

                ShapeLoop:
                for (Shape shape : shapeSet) {
                    PixelDistance bestLoc = null;

                    for (int yOffset : yOffsets) {
                        final int y = y0 + yOffset;
                        PixelDistance loc = eval(shape, x0, y, MIDDLE_LEFT);

                        if ((loc != null) && (loc.d <= params.maxDistanceLow)) {
                            if ((bestLoc == null) || (bestLoc.d > loc.d)) {
                                bestLoc = loc;
                            }
                        } else if (y == y0) {
                            // This is the very first (best guess) location tried.
                            // If eval is really bad, stop immediately
                            if ((loc == null) || (loc.d >= params.reallyBadDistance)) {
                                rangePerf.abandons++;

                                continue ShapeLoop;
                            }
                        }
                    }

                    if (bestLoc != null) {
                        // Special case: NOTEHEAD_VOID mistaken for NOTEHEAD_BLACK
                        if (shape == Shape.NOTEHEAD_BLACK) {
                            Shape newShape = evalBlackAsVoid(bestLoc.x, bestLoc.y, MIDDLE_LEFT);

                            if (newShape != null) {
                                if (usesHollowTemplate(line.getStaff(), newShape)) {
                                    continue; // Found by the book template
                                }

                                shape = newShape;
                            }
                        }

                        // Weak stemless heads can be discarded immediately
                        if (isWeakStemLessHead(shape, bestLoc)) {
                            continue;
                        }

                        final HeadInter head = createInter(
                                bestLoc,
                                MIDDLE_LEFT,
                                shape,
                                line.getStaff(),
                                pitch);

                        if (head != null) {
                            heads.add(head);
                        }
                    }
                }
            }
            // Aggregate matching inters
            heads = aggregateMatches(heads);

            // Check conflict with seed-based instances
            heads = filterSeedConflicts(heads, competitors);

            // Make sure we have an underlying glyph for each head
            for (Iterator<HeadInter> it = heads.iterator(); it.hasNext();) {
                final HeadInter inter = it.next();
                final Template template = catalog.getTemplate(inter.getShape());
                final Glyph glyph = inter.retrieveGlyph(template, image);

                if (glyph != null && fillsItsShape(inter, template)) {
                    sig.addVertex(inter);
                } else {
                    it.remove();
                }
            }

            return heads;
        }

        //-------------//
        // lookupSeeds //
        //-------------//
        /**
         * Try both horizontal sides of every stem seed encountered in line with all
         * possible stem-based shapes, and keep the best match per shape and side.
         * <p>
         * For each best match of sufficient grade, we also record the actual abscissa distance
         * between seed line and head bounds.
         * This information will be later consolidated at sheet level, per head shape and side.
         *
         * @return the stem-based head inters created
         */
        private List<HeadInter> lookupSeeds ()
        {
            // Intersected seeds in the area, the ones reaching the pitch middle apart.
            // A seed reaching only a tip is no stem where it runs along a barline, whose serif
            // would then read as a head hanging from it.
            final List<Glyph> seeds = getGlyphsSlice(systemSeeds, tipSeedsArea);
            final Set<Glyph> middleSeeds = new HashSet<>(
                    Glyphs.intersectedGlyphs(seeds, seedsArea));
            seeds.removeIf(seed -> !middleSeeds.contains(seed) && isOnBar(seed));

            // Use one anchor for each horizontal side of the stem seed
            final Anchor[] anchors = new Anchor[] { LEFT_STEM, RIGHT_STEM };

            for (Glyph seed : seeds) {
                if (seed.isVip()) {
                    logger.info("VIP lookupSeeds for seed#{}", seed.getId());
                }

                // Compute precise stem link point.
                // x value is driven by seed alignment, y value by line(s)
                int x0 = (int) Math.rint(seed.getCenter2D().getX()); // Rough x value
                double yLine = line.yAt(x0); // Rather good line y value
                final Point2D top = seed.getStartPoint(Orientation.VERTICAL);
                final Point2D bot = seed.getStopPoint(Orientation.VERTICAL);
                x0 = (int) Math.rint(LineUtil.xAtY(top, bot, yLine)); // Precise x value

                final int y0 = getTheoreticalOrdinate(x0); // Precise y value

                for (Anchor anchor : anchors) {
                    // For each stem side and for each possible shape,
                    // keep the best match (if acceptable) among all locations tried.
                    ShapeLoop:
                    for (Shape shape : scannerTemplateNotesStem) {
                        if (!middleSeeds.contains(seed) && !TIP_STEMMED.contains(shape)) {
                            continue;
                        }

                        PixelDistance bestLoc = null;

                        // Brute force: explore the whole rectangle around (x0, y0)
                        for (int yOffset : yOffsets) {
                            final int y = y0 + yOffset;

                            for (int xOffset : xOffsets) {
                                final int x = x0 + xOffset;
                                final PixelDistance loc = eval(shape, x, y, anchor);

                                if ((loc != null) && (loc.d <= params.maxDistanceLow)) {
                                    if ((bestLoc == null) || (bestLoc.d > loc.d)) {
                                        bestLoc = loc;
                                    }
                                } else if ((x == x0) && (y == y0)) {
                                    // This is the very first (best guess) location tried.
                                    // If eval is really bad, stop immediately
                                    if ((loc == null) || (loc.d >= params.reallyBadDistance)) {
                                        seedsPerf.abandons++;

                                        continue ShapeLoop;
                                    }
                                }
                            }
                        }

                        if (bestLoc == null) {
                            continue;
                        }

                        // Special case: NOTEHEAD_VOID mistaken for NOTEHEAD_BLACK
                        if (shape == Shape.NOTEHEAD_BLACK) {
                            final Shape newShape = evalBlackAsVoid(bestLoc.x, bestLoc.y, anchor);

                            if (newShape != null) {
                                if (usesHollowTemplate(line.getStaff(), newShape)) {
                                    continue; // Found by the book template
                                }

                                shape = newShape;
                            }
                        }

                        final HeadInter head = createInter(
                                bestLoc,
                                anchor,
                                shape,
                                line.getStaff(),
                                pitch);
                        if (head == null) {
                            continue;
                        }

                        final Template template = catalog.getTemplate(shape);
                        final Glyph glyph = head.retrieveGlyph(template, image);

                        if (glyph == null || !fillsItsShape(head, template)) {
                            continue;
                        }

                        sig.addVertex(head);
                        heads.add(head);

                        if (head.getGrade() < Grades.goodInterGrade) {
                            continue;
                        }

                        // Collect actual dx between head and seed
                        // Dx is positive if outside head box and negative if inside
                        final HorizontalSide hSide = (anchor == LEFT_STEM) ? LEFT : RIGHT;
                        final Rectangle box = head.getBounds();
                        final double dx = (hSide == LEFT) ? box.x - x0 + 0.5
                                : x0 + 0.5 - (box.x + box.width - 1);
                        tally.putDx(head, hSide, dx);
                    }
                }
            }

            return heads;
        }
    }

    //------------------//
    // StaffLineAdapter //
    //------------------//
    /**
     * Adapter for staff line.
     */
    private class StaffLineAdapter
            extends LineAdapter
    {
        private final LineInfo line;

        StaffLineAdapter (Staff staff,
                          LineInfo line)
        {
            super(staff, "");
            this.line = line;
        }

        @Override
        public Area getArea (double above,
                             double below)
        {
            NaturalSpline spline = line.getSpline();
            GeoPath path = new GeoPath();
            AffineTransform at;

            // Top line
            at = AffineTransform.getTranslateInstance(0, above);
            path.append(spline.getPathIterator(at), false);

            // Bottom line (reversed)
            at = AffineTransform.getTranslateInstance(0, below + 1);
            path.append(ReversePathIterator.getReversePathIterator(spline, at), true);

            path.closePath();

            return new Area(path);
        }

        @Override
        public int getLeftAbscissa ()
        {
            return (int) Math.floor(line.getEndPoint(LEFT).getX());
        }

        @Override
        public int getRightAbscissa ()
        {
            return (int) Math.floor(line.getEndPoint(RIGHT).getX());
        }

        @Override
        public double yAt (double x)
        {
            return line.yAt(x);
        }

        @Override
        public int yAt (int x)
        {
            return line.yAt(x);
        }
    }
}
