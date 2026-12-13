//------------------------------------------------------------------------------------------------//
//                                                                                                //
//                                         O p e n C v                                          //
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
package org.audiveris.omr.image;

import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.global.opencv_imgproc;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Class <code>OpenCv</code> is the one access to OpenCV (C++ via Bytedeco) shared by the
 * pixel kernels that use it: head template matching (CrossTemplate) and the BEAMS spot buffer
 * (median, gaussian, gray closing).
 * <p>
 * Each kernel keeps its pure-Java code and uses it by default or when OpenCV cannot be loaded;
 * pass {@code -Daudiveris.opencv=true} to opt into OpenCV.
 * The OpenCV versions are written to give the very same pixels as the Java ones.
 */
public final class OpenCv
{
    //~ Static fields/initializers -----------------------------------------------------------------

    private static final Logger logger = LoggerFactory.getLogger(OpenCv.class);

    /** Whether OpenCV may be used; default false (Java), {@code -Daudiveris.opencv=true} to enable. */
    public static final boolean ENABLED = Boolean.parseBoolean(
            System.getProperty("audiveris.opencv", "false"));

    private static final boolean AVAILABLE = check();

    //~ Constructors -------------------------------------------------------------------------------

    private OpenCv ()
    {
    }

    //~ Static Methods -----------------------------------------------------------------------------

    private static boolean check ()
    {
        if (!ENABLED) {
            return false;
        }

        try {
            try (Mat m = new Mat(1, 1, opencv_core.CV_8UC1)) {
                return !m.empty();
            }
        } catch (Throwable ex) {
            logger.warn("OpenCV unavailable, falling back to Java", ex);
            return false;
        }
    }

    //-------------//
    // isAvailable //
    //-------------//
    /**
     * Report whether OpenCV is enabled and loaded.
     *
     * @return true if the OpenCV kernels can be used
     */
    public static boolean isAvailable ()
    {
        return AVAILABLE;
    }

    //-----------//
    // putFloats //
    //-----------//
    /**
     * Copy floats into a continuous CV_32FC1 matrix.
     *
     * @param mat  target matrix
     * @param data values, row by row
     */
    public static void putFloats (Mat mat,
                                  float[] data)
    {
        final FloatBuffer buf = mat.createBuffer();
        buf.put(data);
    }

    //----------//
    // putBytes //
    //----------//
    /**
     * Copy bytes into a continuous CV_8UC1 matrix.
     *
     * @param mat  target matrix
     * @param data values, row by row
     */
    public static void putBytes (Mat mat,
                                 byte[] data)
    {
        final ByteBuffer buf = mat.createBuffer();
        buf.put(data);
    }

    //----------//
    // getBytes //
    //----------//
    /**
     * Copy a CV_8UC1 matrix into bytes.
     *
     * @param mat  source matrix
     * @param data target, row by row
     */
    public static void getBytes (Mat mat,
                                 byte[] data)
    {
        if (!mat.isContinuous()) {
            try (Mat cont = mat.clone()) {
                getBytes(cont, data);
                return;
            }
        }

        final ByteBuffer buf = mat.createBuffer();
        buf.get(data);
    }

    //--------------//
    // toFloatArray //
    //--------------//
    /**
     * Copy a CV_32FC1 matrix into a new float array.
     *
     * @param mat source matrix
     * @return its values, row by row
     */
    public static float[] toFloatArray (Mat mat)
    {
        if (!mat.isContinuous()) {
            try (Mat cont = mat.clone()) {
                return toFloatArray(cont);
            }
        }

        final float[] out = new float[(int) mat.total()];
        final FloatBuffer buf = mat.createBuffer();
        buf.get(out);
        return out;
    }

    //-----------//
    // byteImage //
    //-----------//
    /**
     * Build a CV_8UC1 matrix from gray pixels.
     *
     * @param pixels gray values, row by row
     * @param w      width
     * @param h      height
     * @return the new matrix (to be closed by caller)
     */
    public static Mat byteImage (byte[] pixels,
                                 int w,
                                 int h)
    {
        final Mat mat = new Mat(h, w, opencv_core.CV_8UC1);
        putBytes(mat, pixels);
        return mat;
    }

    //--------//
    // median //
    //--------//
    /**
     * Median filter, as MedianGrayFilter does it: the window shrinks at image borders, so a
     * border pixel of a 3x3 filter keeps its value.
     *
     * @param src    input pixels
     * @param dst    output pixels
     * @param w      width
     * @param h      height
     * @param radius 1 for 3x3, 2 for 5x5
     */
    public static void median (byte[] src,
                               byte[] dst,
                               int w,
                               int h,
                               int radius)
    {
        try (Mat in = byteImage(src, w, h);
             Mat out = new Mat()) {
            opencv_imgproc.medianBlur(in, out, (2 * radius) + 1);
            getBytes(out, dst);
        }

        // Within 'radius' of a border, Java shrinks the window: redo these pixels in Java
        for (int y = 0; y < h; y++) {
            final boolean rowBorder = (y < radius) || (y >= (h - radius));

            for (int x = 0; x < w; x++) {
                if (rowBorder || (x < radius) || (x >= (w - radius))) {
                    dst[(y * w) + x] = (byte) shrunkMedian(src, w, h, x, y, radius);
                }
            }
        }
    }

    private static int shrunkMedian (byte[] src,
                                     int w,
                                     int h,
                                     int x,
                                     int y,
                                     int radius)
    {
        final int rad = Math.min(
                radius,
                Math.min(Math.min(x, y), Math.min(w - 1 - x, h - 1 - y)));
        final int[] histogram = new int[256];

        for (int i = x - rad; i <= (x + rad); i++) {
            for (int j = y - rad; j <= (y + rad); j++) {
                histogram[src[(j * w) + i] & 0xFF]++;
            }
        }

        final int side = (2 * rad) + 1;
        final int medianCount = ((side * side) + 1) / 2;
        int median = 255;
        int sum = 0;

        while (sum < medianCount) {
            sum += histogram[median];
            median--;
        }

        return median + 1;
    }

    //-----------//
    // separable //
    //-----------//
    /**
     * Separable 8-bit filter, as GaussianGrayFilter does it: a horizontal pass rounded to
     * 8 bits, then a vertical pass, with replicated borders.
     *
     * @param src    input pixels
     * @param dst    output pixels
     * @param w      width
     * @param h      height
     * @param kernel 1D kernel (odd size)
     */
    public static void separable (byte[] src,
                                  byte[] dst,
                                  int w,
                                  int h,
                                  float[] kernel)
    {
        try (Mat in = byteImage(src, w, h);
             Mat row = new Mat(1, kernel.length, opencv_core.CV_32FC1);
             Mat col = new Mat(kernel.length, 1, opencv_core.CV_32FC1);
             Mat tmp = new Mat();
             Mat out = new Mat();
             Point anchor = new Point(-1, -1)) {
            putFloats(row, kernel);
            putFloats(col, kernel);
            opencv_imgproc.filter2D(
                    in,
                    tmp,
                    opencv_core.CV_8U,
                    row,
                    anchor,
                    0,
                    opencv_core.BORDER_REPLICATE);
            opencv_imgproc.filter2D(
                    tmp,
                    out,
                    opencv_core.CV_8U,
                    col,
                    anchor,
                    0,
                    opencv_core.BORDER_REPLICATE);
            getBytes(out, dst);
        }
    }

    //-----------//
    // flatClose //
    //-----------//
    /**
     * Gray closing (dilation then erosion) by a flat symmetric structure element, as
     * MorphoProcessor does it: pixels outside the image are ignored.
     *
     * @param pixels     pixels, modified in place
     * @param w          width
     * @param h          height
     * @param halfWidths per row of the element, from top: half width, or -1 for an empty row
     */
    public static void flatClose (byte[] pixels,
                                  int w,
                                  int h,
                                  int[] halfWidths)
    {
        int cMax = 0;

        for (int c : halfWidths) {
            cMax = Math.max(cMax, c);
        }

        final int kw = (2 * cMax) + 1;
        final int kh = halfWidths.length;
        final byte[] k = new byte[kw * kh];

        for (int r = 0; r < kh; r++) {
            for (int dx = -halfWidths[r]; dx <= halfWidths[r]; dx++) {
                k[(r * kw) + cMax + dx] = 1;
            }
        }

        try (Mat in = byteImage(pixels, w, h);
             Mat kernel = new Mat(kh, kw, opencv_core.CV_8UC1);
             Mat dilated = new Mat();
             Mat closed = new Mat();
             Point anchor = new Point(-1, -1);
             Scalar border = opencv_imgproc.morphologyDefaultBorderValue()) {
            putBytes(kernel, k);
            opencv_imgproc.dilate(
                    in,
                    dilated,
                    kernel,
                    anchor,
                    1,
                    opencv_core.BORDER_CONSTANT,
                    border);
            opencv_imgproc.erode(
                    dilated,
                    closed,
                    kernel,
                    anchor,
                    1,
                    opencv_core.BORDER_CONSTANT,
                    border);
            getBytes(closed, pixels);
        }
    }
}
