package com.almanara.edms.document.signature.service;

import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.Locale;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Checks that signature bytes really are a PNG or JPEG of a sane size, before they are stored and again right
 * before they are embedded in a document (so images stored earlier cannot reach the PDF converter unchecked).
 * The dimensions come from the image header through an {@link ImageReader}; the pixels are never decoded here.
 */
public final class SignatureImageValidator {

    public static final int MAX_DIMENSION = 4000;
    public static final long MAX_PIXELS = 12_000_000L;

    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";

    private SignatureImageValidator() {
    }

    /** Validates the content alone (the type is taken from the magic bytes). */
    public static void validate(byte[] image) {
        validate(image, null);
    }

    /**
     * @param declaredMime the MIME type the client declared, or null when only the content is to be checked;
     *                     it must equal the type the magic bytes show
     * @throws IllegalArgumentException when the content is not a PNG/JPEG matching the declared type, cannot be
     *                                  read, or is larger than {@value #MAX_DIMENSION}x{@value #MAX_DIMENSION}
     *                                  pixels or {@value #MAX_PIXELS} pixels in total
     */
    public static void validate(byte[] image, String declaredMime) {
        String detected = detectMime(image);
        if (detected == null) {
            throw new InvalidSignatureImageException("Signature must be a valid PNG or JPEG image.");
        }
        if (declaredMime != null && !detected.equalsIgnoreCase(declaredMime.trim())) {
            throw new InvalidSignatureImageException("Signature content does not match its declared type " + declaredMime
                    + ": the file is not a " + (PNG.equalsIgnoreCase(declaredMime.trim()) ? "PNG" : "JPEG") + ".");
        }

        int[] size = readSize(image, detected);
        int width = size[0];
        int height = size[1];
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION
                || (long) width * height > MAX_PIXELS) {
            throw new InvalidSignatureImageException("Signature image dimensions " + width + "x" + height
                    + " are not allowed (max " + MAX_DIMENSION + "x" + MAX_DIMENSION + " and " + MAX_PIXELS
                    + " pixels).");
        }
    }

    /** Validates the content alone and returns its {width, height} in pixels, read from the header. */
    public static int[] validatedDimensions(byte[] image) {
        validate(image);
        return readSize(image, detectMime(image));
    }

    private static String detectMime(byte[] image) {
        if (image == null || image.length < 8) {
            return null;
        }
        if ((image[0] & 0xFF) == 0x89 && image[1] == 'P' && image[2] == 'N' && image[3] == 'G' && image[4] == 0x0D
                && image[5] == 0x0A && image[6] == 0x1A && image[7] == 0x0A) {
            return PNG;
        }
        if ((image[0] & 0xFF) == 0xFF && (image[1] & 0xFF) == 0xD8 && (image[2] & 0xFF) == 0xFF) {
            return JPEG;
        }
        return null;
    }

    /** Width and height from the header, using a reader whose format agrees with the magic bytes. */
    private static int[] readSize(byte[] image, String detectedMime) {
        try (ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            while (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    boolean matches = PNG.equals(detectedMime) ? format.contains("png") : format.contains("jpeg")
                            || format.contains("jpg");
                    if (!matches) {
                        continue;
                    }
                    reader.setInput(stream, true, true);
                    return new int[] { reader.getWidth(0), reader.getHeight(0) };
                } finally {
                    reader.dispose();
                }
            }
        } catch (Exception e) {
            throw new InvalidSignatureImageException("Signature image could not be read.");
        }
        throw new InvalidSignatureImageException("Signature image could not be read.");
    }
}
