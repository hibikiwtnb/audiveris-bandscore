//------------------------------------------------------------------------------------------------//
//                                                                                                //
//                                     O p e n C v T e s t                                        //
//                                                                                                //
//------------------------------------------------------------------------------------------------//
package org.audiveris.omr.image;

import ij.process.ByteProcessor;

import org.junit.Test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.Random;

import javax.imageio.ImageIO;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;

/**
 * Checks that the OpenCV kernels give the very same pixels as their pure-Java versions.
 * <p>
 * Real pages are also checked when {@code OPENCV_TEST_PAGES=<dir of png>} is set.
 */
public class OpenCvTest
{
    private static void checkAll (byte[] pixels,
                                  int w,
                                  int h,
                                  String label)
    {
        // Median
        final ByteProcessor src = new ByteProcessor(w, h, pixels.clone());
        final ByteProcessor jMed = new ByteProcessor(w, h);
        final byte[] cMed = new byte[w * h];
        new MedianGrayFilter(1).filterJava(src, jMed);
        OpenCv.median(pixels, cMed, w, h, 1);
        assertArrayEquals(label + " median", (byte[]) jMed.getPixels(), cMed);

        // Gaussian, on the median output as SpotsBuilder does
        final GaussianGrayFilter gf = new GaussianGrayFilter(1);
        final ByteProcessor jGau = new ByteProcessor(w, h);
        final byte[] cGau = new byte[w * h];
        gf.filterJava(jMed, jGau);
        OpenCv.separable(cMed, cGau, w, h, GaussianGrayFilter.makeKernel(1).getKernelData(null));
        assertArrayEquals(label + " gaussian", (byte[]) jGau.getPixels(), cGau);

        // Closing, beam heights as in SpotsBuilder (diameter = 0.8 * beam)
        for (int beam = 3; beam <= 20; beam += 3) {
            final float radius = (float) ((beam * 0.8) - 1) / 2;
            final StructureElement se = new StructureElement(0, 1, radius, new int[] { 0, 0 });
            final int[] hw = new MorphoProcessor(se).rowHalfWidths();
            final byte[] j = cGau.clone();
            final byte[] c = cGau.clone();
            MorphoProcessor.closeJava(j, w, h, hw);
            OpenCv.flatClose(c, w, h, hw);
            assertArrayEquals(label + " close beam " + beam, j, c);
        }
    }

    @Test
    public void testSynthetic ()
    {
        if (OpenCv.ENABLED) {
            assertTrue("OpenCV must load", OpenCv.isAvailable());
        }

        final Random rnd = new Random(20261212);
        final int[][] sizes = { { 1, 1 }, { 2, 3 }, { 3, 3 }, { 17, 5 }, { 97, 61 }, { 640, 480 } };

        for (int[] size : sizes) {
            final int w = size[0];
            final int h = size[1];
            final byte[] noise = new byte[w * h];
            rnd.nextBytes(noise);
            checkAll(noise, w, h, "noise " + w + "x" + h);

            final byte[] binary = new byte[w * h];
            Arrays.fill(binary, (byte) 255);

            for (int k = 0; k < (w * h) / 8; k++) {
                binary[rnd.nextInt(w * h)] = 0;
            }

            checkAll(binary, w, h, "binary " + w + "x" + h);
        }
    }

    @Test
    public void testPages ()
            throws Exception
    {
        final String dir = System.getenv("OPENCV_TEST_PAGES");

        if (dir == null) {
            return;
        }

        final File[] files = new File(dir).listFiles( (d, n) -> n.endsWith(".png"));
        Arrays.sort(files);

        for (File f : files) {
            final BufferedImage img = ImageIO.read(f);
            final int w = img.getWidth();
            final int h = img.getHeight();
            final BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
            gray.getGraphics().drawImage(img, 0, 0, null);
            final byte[] pixels = (byte[]) new ByteProcessor(gray).getPixels();

            // As a page binary buffer (black ink on white)
            final byte[] binary = new byte[pixels.length];

            for (int i = 0; i < pixels.length; i++) {
                binary[i] = ((pixels[i] & 0xFF) < 160) ? 0 : (byte) 255;
            }

            checkAll(binary, w, h, f.getName() + " binary");
            checkAll(pixels, w, h, f.getName() + " gray");
            System.out.println("OpenCvTest page ok: " + f.getName() + " " + w + "x" + h);
        }
    }
}
