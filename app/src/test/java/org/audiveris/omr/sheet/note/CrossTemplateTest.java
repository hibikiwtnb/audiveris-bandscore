//------------------------------------------------------------------------------------------------//
//                                                                                                //
//                               C r o s s T e m p l a t e T e s t                                //
//                                                                                                //
//------------------------------------------------------------------------------------------------//
package org.audiveris.omr.sheet.note;

import org.bytedeco.opencv.opencv_core.Mat;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Verifies numerical equivalence between the OpenCV (matchTemplate / filter2D) path and the
 * pure-Java correlation, notchInk, and bodyInk computations in {@link CrossTemplate}.
 */
public class CrossTemplateTest
{
    @Test
    public void testSolidTemplateMatchesJava ()
    {
        assertMatchesJava(false, 1.0, 1e-6);
        assertMatchesJava(false, 1.35, 1e-6);
    }

    @Test
    public void testHollowTemplateMatchesJava ()
    {
        assertMatchesJava(true, 1.0, 1e-6);
        assertMatchesJava(true, 1.25, 1e-6);
    }

    @Test
    public void testFlatPatchReturnsZero ()
    {
        final float[][] ink = makeRingTemplate(19);
        final CrossTemplate.Scaled scaled = new CrossTemplate.Scaled(ink, 1.0, false);
        final int padSize = scaled.half + 2;
        final int w = 40;
        final int hgt = 40;
        final int stride = w + (2 * padSize);
        final int padH = hgt + (2 * padSize);
        final float[] dark = new float[padH * stride]; // All white (0 variance)

        final CrossTemplate.Band.Pad pad = new CrossTemplate.Band.Pad(dark, stride, padSize, padSize, 0, 0);

        try (Mat padMat = pad.toMat(padH)) {
            final CrossTemplate.Prepared javaPr = new CrossTemplate.Prepared(scaled, pad);
            final CrossTemplate.Prepared cvPr = new CrossTemplate.Prepared(
                    scaled, pad, padMat, padH, false);

            assertEquals(0.0, javaPr.correlation(pad, 20, 20), 1e-9);
            assertEquals(0.0, cvPr.correlation(pad, 20, 20), 1e-6);
        }
    }

    private static void assertMatchesJava (boolean hollow,
                                         double scale,
                                         double tol)
    {
        final Random rng = new Random(42 + (hollow ? 100 : 0) + (int) (scale * 100));
        final float[][] ink = makeRingTemplate(21);
        final CrossTemplate.Scaled scaled = new CrossTemplate.Scaled(ink, scale, hollow);

        final int padSize = scaled.half + 4;
        final int w = 120;
        final int hgt = 80;
        final int stride = w + (2 * padSize);
        final int padH = hgt + (2 * padSize);
        final float[] dark = new float[padH * stride];

        for (int y = 0; y < hgt; y++) {
            for (int x = 0; x < w; x++) {
                dark[((y + padSize) * stride) + (x + padSize)] = rng.nextFloat();
            }
        }

        final CrossTemplate.Band.Pad pad = new CrossTemplate.Band.Pad(
                dark, stride, padSize, padSize, 100, 200);

        try (Mat padMat = pad.toMat(padH)) {
            final CrossTemplate.Prepared javaPr = new CrossTemplate.Prepared(scaled, pad);
            final CrossTemplate.Prepared cvPr = new CrossTemplate.Prepared(
                    scaled, pad, padMat, padH, hollow);

            double maxCorrDiff = 0;
            double maxNotchDiff = 0;
            double maxBodyDiff = 0;

            for (int i = 0; i < 100; i++) {
                final int x = 100 + scaled.half + rng.nextInt(w - (2 * scaled.half));
                final int y = 200 + scaled.half + rng.nextInt(hgt - (2 * scaled.half));

                final double jCorr = javaPr.correlation(pad, x, y);
                final double cCorr = cvPr.correlation(pad, x, y);
                maxCorrDiff = Math.max(maxCorrDiff, Math.abs(jCorr - cCorr));
                assertEquals("corr at " + x + "," + y, jCorr, cCorr, tol);

                final double jNotch = javaPr.notchInk(pad, x, y);
                final double cNotch = cvPr.notchInk(pad, x, y);
                maxNotchDiff = Math.max(maxNotchDiff, Math.abs(jNotch - cNotch));
                assertEquals("notchInk at " + x + "," + y, jNotch, cNotch, tol);

                if (hollow) {
                    final double jBody = javaPr.bodyInk(pad, x, y);
                    final double cBody = cvPr.bodyInk(pad, x, y);
                    maxBodyDiff = Math.max(maxBodyDiff, Math.abs(jBody - cBody));
                    assertEquals("bodyInk at " + x + "," + y, jBody, cBody, tol);
                }
            }

            assertTrue(maxCorrDiff <= tol);
            assertTrue(maxNotchDiff <= tol);
            assertTrue(maxBodyDiff <= tol);
        }
    }

    private static float[][] makeRingTemplate (int size)
    {
        final float[][] ink = new float[size][size];
        final double c = (size - 1) / 2.0;

        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                final double r = Math.hypot(x - c, y - c);
                if ((r >= 3.0) && (r <= 6.5)) {
                    ink[y][x] = 0.85f;
                } else {
                    ink[y][x] = 0.05f;
                }
            }
        }

        return ink;
    }
}
