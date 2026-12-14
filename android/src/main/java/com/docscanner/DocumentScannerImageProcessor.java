// DocumentScannerImageProcessor.java

package com.docscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import androidx.exifinterface.media.ExifInterface;

import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Shared image/PDF processing used both by the module (normal path) and by
 * {@link DocumentScannerProxyActivity} (recovery path).
 *
 * <p>Results are returned as JSON objects so they can be persisted to disk and
 * later converted to a React Native {@code WritableMap} by
 * {@link ScanResultStore#toWritableMap(JSONObject)}.
 */
public final class DocumentScannerImageProcessor {

    private static final String TAG = "DocumentScannerImageProcessor";

    private DocumentScannerImageProcessor() {
    }

    public static JSONObject processImage(
            Context context,
            Uri imageUri,
            DocumentScannerOptions options,
            Location location) throws IOException, JSONException {
        InputStream inputStream = context.getContentResolver().openInputStream(imageUri);
        if (inputStream == null) {
            return null;
        }

        byte[] imageBytes;
        try {
            imageBytes = readBytes(inputStream);
        } finally {
            inputStream.close();
        }

        BitmapFactory.Options decodeOptions = new BitmapFactory.Options();
        decodeOptions.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length, decodeOptions);
        if (bitmap == null) {
            return null;
        }

        // Cap the long edge if the caller supplied maxWidth / maxHeight.
        // Both are honored: the smaller scale factor wins so neither axis
        // exceeds its cap. Done BEFORE compress() so the encoded JPEG
        // carries the smaller dimensions + proportionally smaller bytes.
        bitmap = resizeBitmapIfNeeded(bitmap, options.maxWidth, options.maxHeight);

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        int qualityPercent = (int) (options.quality * 100);
        bitmap.compress(Bitmap.CompressFormat.JPEG, qualityPercent, outputStream);
        byte[] processedImageBytes = outputStream.toByteArray();
        outputStream.close();

        // Save to cache directory
        String fileName = UUID.randomUUID().toString() + ".jpg";
        File cacheDir = context.getCacheDir();
        File imageFile = new File(cacheDir, fileName);

        FileOutputStream fileOutputStream = new FileOutputStream(imageFile);
        fileOutputStream.write(processedImageBytes);
        fileOutputStream.close();

        JSONObject exifData = null;
        if (options.includeExif) {
            exifData = writeExifToFile(context, imageFile, bitmap.getWidth(), bitmap.getHeight(), location);
        }

        // Re-read file size after EXIF write (EXIF modifies the file)
        long fileSize = imageFile.length();

        JSONObject imageObject = new JSONObject();
        imageObject.put("uri", Uri.fromFile(imageFile).toString());
        imageObject.put("fileName", fileName);
        imageObject.put("type", "image/jpeg");
        imageObject.put("width", bitmap.getWidth());
        imageObject.put("height", bitmap.getHeight());
        imageObject.put("fileSize", (int) fileSize);

        // Add base64 if requested (re-read if EXIF was written)
        if (options.includeBase64) {
            if (options.includeExif) {
                InputStream rereadStream = new FileInputStream(imageFile);
                byte[] finalBytes;
                try {
                    finalBytes = readBytes(rereadStream);
                } finally {
                    rereadStream.close();
                }
                imageObject.put("base64", Base64.encodeToString(finalBytes, Base64.NO_WRAP));
            } else {
                imageObject.put("base64", Base64.encodeToString(processedImageBytes, Base64.NO_WRAP));
            }
        }

        if (exifData != null) {
            imageObject.put("exif", exifData);
        }

        bitmap.recycle();

        return imageObject;
    }

    /**
     * Copies the ML Kit PDF into the app cache directory so the URI stays
     * valid after the scanner activity is gone. Note: the PDF is built by
     * ML Kit at its own resolution — quality, maxWidth/maxHeight and EXIF
     * options do not apply to it.
     */
    public static JSONObject processPdf(
            Context context,
            GmsDocumentScanningResult.Pdf pdf,
            DocumentScannerOptions options) throws IOException, JSONException {
        InputStream inputStream = context.getContentResolver().openInputStream(pdf.getUri());
        if (inputStream == null) {
            return null;
        }

        byte[] pdfBytes;
        try {
            pdfBytes = readBytes(inputStream);
        } finally {
            inputStream.close();
        }

        String fileName = UUID.randomUUID().toString() + ".pdf";
        File pdfFile = new File(context.getCacheDir(), fileName);

        FileOutputStream fileOutputStream = new FileOutputStream(pdfFile);
        fileOutputStream.write(pdfBytes);
        fileOutputStream.close();

        JSONObject pdfObject = new JSONObject();
        pdfObject.put("uri", Uri.fromFile(pdfFile).toString());
        pdfObject.put("pageCount", pdf.getPageCount());
        pdfObject.put("fileSize", pdfBytes.length);
        pdfObject.put("fileName", fileName);
        pdfObject.put("type", "application/pdf");
        return pdfObject;
    }

    private static JSONObject writeExifToFile(
            Context context,
            File imageFile,
            int width,
            int height,
            Location location) {
        JSONObject exifResponse = new JSONObject();

        try {
            ExifInterface exif = new ExifInterface(imageFile.getAbsolutePath());

            // Timestamp
            SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
            String dateString = dateFormat.format(new Date());
            exif.setAttribute(ExifInterface.TAG_DATETIME, dateString);
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateString);
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, dateString);
            exifResponse.put("DateTimeOriginal", dateString);
            exifResponse.put("DateTimeDigitized", dateString);

            // Dimensions
            exif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, String.valueOf(width));
            exif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, String.valueOf(height));
            exifResponse.put("PixelXDimension", width);
            exifResponse.put("PixelYDimension", height);

            // Device info
            String make = Build.MANUFACTURER;
            String model = Build.MODEL;
            exif.setAttribute(ExifInterface.TAG_MAKE, make);
            exif.setAttribute(ExifInterface.TAG_MODEL, model);
            exifResponse.put("Make", make);
            exifResponse.put("Model", model);

            // Software
            String software = "DocumentScanner";
            try {
                android.content.pm.PackageInfo pInfo = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                software = pInfo.packageName;
            } catch (Exception ignored) {
            }
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, software);
            exifResponse.put("Software", software);

            // Color space
            exif.setAttribute(ExifInterface.TAG_COLOR_SPACE, String.valueOf(ExifInterface.COLOR_SPACE_S_RGB));
            exifResponse.put("ColorSpace", 1);

            // GPS data
            if (location != null) {
                exif.setGpsInfo(location);

                exifResponse.put("GPSLatitude", location.getLatitude());
                exifResponse.put("GPSLongitude", location.getLongitude());
                exifResponse.put("GPSAltitude", location.getAltitude());
                exifResponse.put("GPSHorizontalAccuracy", location.getAccuracy());

                SimpleDateFormat utcFormat = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
                utcFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
                exifResponse.put("GPSDateTimeUTC", utcFormat.format(new Date(location.getTime())));
            }

            exif.saveAttributes();
        } catch (IOException | JSONException e) {
            Log.e(TAG, "Error writing EXIF data", e);
        }

        return exifResponse;
    }

    private static byte[] readBytes(InputStream inputStream) throws IOException {
        ByteArrayOutputStream byteBuffer = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int len;
        while ((len = inputStream.read(buffer)) != -1) {
            byteBuffer.write(buffer, 0, len);
        }
        return byteBuffer.toByteArray();
    }

    /**
     * Cap the long edge of the bitmap at maxWidth × maxHeight (both
     * applied; smaller scale factor wins so neither axis exceeds its
     * cap). Returns the input unchanged when either cap is zero/missing
     * or when the bitmap is already within bounds. Aspect ratio
     * preserved. Recycles the original bitmap when a resized copy is
     * produced — the caller MUST NOT keep a reference to the original
     * after this call.
     */
    private static Bitmap resizeBitmapIfNeeded(Bitmap bitmap, double maxWidth, double maxHeight) {
        if (maxWidth <= 0 || maxHeight <= 0) return bitmap;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= maxWidth && height <= maxHeight) return bitmap;
        double scale = Math.min(maxWidth / (double) width, maxHeight / (double) height);
        int newWidth = (int) Math.floor(width * scale);
        int newHeight = (int) Math.floor(height * scale);
        Bitmap resized = Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true);
        if (resized != bitmap) {
            bitmap.recycle();
        }
        return resized;
    }
}
