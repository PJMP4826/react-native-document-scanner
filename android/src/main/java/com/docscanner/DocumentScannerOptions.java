// DocumentScannerOptions.java

package com.docscanner;

import com.facebook.react.bridge.ReadableMap;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Plain representation of the scanner options.
 *
 * <p>The options are serialized to JSON when the module hands the scan off to
 * {@link DocumentScannerProxyActivity}. This keeps the proxy independent from
 * the React bridge (the bridge may not exist anymore when the proxy is
 * recreated to receive the result), while keeping a single source of truth for
 * the option values.
 */
public final class DocumentScannerOptions {

    public double quality = 1.0;
    public boolean includeBase64 = false;
    public boolean includeExif = false;
    public boolean includeLocationExif = false;
    public boolean includePdf = false;
    public int pageLimit = 10;
    public boolean galleryImportAllowed = false;
    public String scannerMode = "full";
    public double maxWidth = 0;
    public double maxHeight = 0;

    public static DocumentScannerOptions fromReadableMap(ReadableMap map) {
        DocumentScannerOptions options = new DocumentScannerOptions();
        if (map == null) {
            return options;
        }
        if (map.hasKey("quality")) {
            options.quality = map.getDouble("quality");
        }
        if (map.hasKey("includeBase64")) {
            options.includeBase64 = map.getBoolean("includeBase64");
        }
        if (map.hasKey("includeExif")) {
            options.includeExif = map.getBoolean("includeExif");
        }
        if (map.hasKey("includeLocationExif")) {
            options.includeLocationExif = map.getBoolean("includeLocationExif");
        }
        if (map.hasKey("includePdf")) {
            options.includePdf = map.getBoolean("includePdf");
        }
        if (map.hasKey("pageLimit")) {
            options.pageLimit = Math.max(1, (int) map.getDouble("pageLimit"));
        }
        if (map.hasKey("galleryImportAllowed")) {
            options.galleryImportAllowed = map.getBoolean("galleryImportAllowed");
        }
        if (map.hasKey("scannerMode")) {
            options.scannerMode = map.getString("scannerMode");
        }
        if (map.hasKey("maxWidth")) {
            options.maxWidth = map.getDouble("maxWidth");
        }
        if (map.hasKey("maxHeight")) {
            options.maxHeight = map.getDouble("maxHeight");
        }
        return options;
    }

    public static DocumentScannerOptions fromJson(JSONObject json) {
        DocumentScannerOptions options = new DocumentScannerOptions();
        if (json == null) {
            return options;
        }
        options.quality = json.optDouble("quality", 1.0);
        options.includeBase64 = json.optBoolean("includeBase64", false);
        options.includeExif = json.optBoolean("includeExif", false);
        options.includeLocationExif = json.optBoolean("includeLocationExif", false);
        options.includePdf = json.optBoolean("includePdf", false);
        options.pageLimit = Math.max(1, json.optInt("pageLimit", 10));
        options.galleryImportAllowed = json.optBoolean("galleryImportAllowed", false);
        options.scannerMode = json.optString("scannerMode", "full");
        options.maxWidth = json.optDouble("maxWidth", 0);
        options.maxHeight = json.optDouble("maxHeight", 0);
        return options;
    }

    public static DocumentScannerOptions fromJson(String json) {
        if (json == null) {
            return new DocumentScannerOptions();
        }
        try {
            return fromJson(new JSONObject(json));
        } catch (JSONException e) {
            return new DocumentScannerOptions();
        }
    }

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("quality", quality);
            json.put("includeBase64", includeBase64);
            json.put("includeExif", includeExif);
            json.put("includeLocationExif", includeLocationExif);
            json.put("includePdf", includePdf);
            json.put("pageLimit", pageLimit);
            json.put("galleryImportAllowed", galleryImportAllowed);
            json.put("scannerMode", scannerMode);
            json.put("maxWidth", maxWidth);
            json.put("maxHeight", maxHeight);
        } catch (JSONException e) {
            // All keys/values are primitives, this cannot happen.
        }
        return json;
    }

    public GmsDocumentScannerOptions buildGmsOptions() {
        int mode = GmsDocumentScannerOptions.SCANNER_MODE_FULL;
        if ("base".equals(scannerMode)) {
            mode = GmsDocumentScannerOptions.SCANNER_MODE_BASE;
        } else if ("base_with_filter".equals(scannerMode)) {
            mode = GmsDocumentScannerOptions.SCANNER_MODE_BASE_WITH_FILTER;
        }

        // JPEG pages are always produced so `images` keeps working.
        // The PDF is only requested when the caller asks for it.
        GmsDocumentScannerOptions.Builder builder = new GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(galleryImportAllowed)
                .setPageLimit(Math.max(1, pageLimit))
                .setScannerMode(mode);

        if (includePdf) {
            builder.setResultFormats(
                    GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                    GmsDocumentScannerOptions.RESULT_FORMAT_PDF);
        } else {
            builder.setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG);
        }

        return builder.build();
    }
}
