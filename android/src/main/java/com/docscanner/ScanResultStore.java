// ScanResultStore.java

package com.docscanner;

import android.content.Context;
import android.util.Log;

import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.bridge.WritableNativeArray;
import com.facebook.react.bridge.WritableNativeMap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

/**
 * Persists the last scan result on disk so it survives the app process being
 * recreated while the ML Kit scanner activity is in the foreground.
 *
 * <p>The file lives under {@code cacheDir/document-scanner/pending-result.json}
 * and is written atomically. Both the native proxy activity and the JS layer
 * (through expo-file-system's cache directory) read the same location.
 *
 * <p>Important: this file is only meant as a recovery buffer. JS is responsible
 * for deleting it after it has consumed the result.
 */
public final class ScanResultStore {

    private static final String TAG = "ScanResultStore";

    public static final String DIRECTORY_NAME = "document-scanner";
    public static final String RESULT_FILE_NAME = "pending-result.json";

    private ScanResultStore() {
    }

    public static File directory(Context context) {
        File dir = new File(context.getCacheDir(), DIRECTORY_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "Could not create scan cache directory: " + dir.getAbsolutePath());
        }
        return dir;
    }

    public static File resultFile(Context context) {
        return new File(directory(context), RESULT_FILE_NAME);
    }

    public static void write(Context context, JSONObject result) throws IOException {
        File target = resultFile(context);
        File tmp = new File(directory(context), RESULT_FILE_NAME + ".tmp");

        FileOutputStream output = new FileOutputStream(tmp);
        try {
            output.write(result.toString().getBytes("UTF-8"));
            output.flush();
            output.getFD().sync();
        } finally {
            output.close();
        }

        if (target.exists() && !target.delete()) {
            Log.w(TAG, "Could not delete previous result file");
        }

        if (!tmp.renameTo(target)) {
            // Some file systems refuse to rename over an existing file. Fall
            // back to a plain copy so the result is never left as .tmp only.
            copy(tmp, target);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    public static JSONObject read(Context context) {
        File file = resultFile(context);
        if (!file.exists()) {
            return null;
        }
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            byte[] bytes = readAll(input);
            return new JSONObject(new String(bytes, "UTF-8"));
        } catch (Exception e) {
            Log.e(TAG, "Error reading persisted scan result", e);
            return null;
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    public static void clear(Context context) {
        File file = resultFile(context);
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "Could not delete scan result file");
        }
        File tmp = new File(directory(context), RESULT_FILE_NAME + ".tmp");
        if (tmp.exists() && !tmp.delete()) {
            Log.w(TAG, "Could not delete temporary scan result file");
        }
    }

    public static WritableMap toWritableMap(JSONObject json) {
        WritableMap map = new WritableNativeMap();
        if (json == null) {
            return map;
        }
        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            try {
                putValue(map, key, json.get(key));
            } catch (JSONException e) {
                Log.w(TAG, "Skipping unreadable key " + key, e);
            }
        }
        return map;
    }

    private static WritableArray toWritableArray(JSONArray json) {
        WritableArray array = new WritableNativeArray();
        for (int i = 0; i < json.length(); i++) {
            try {
                putArrayValue(array, json.get(i));
            } catch (JSONException e) {
                Log.w(TAG, "Skipping unreadable array item " + i, e);
            }
        }
        return array;
    }

    private static void putValue(WritableMap map, String key, Object value) {
        if (value == null || value == JSONObject.NULL) {
            map.putNull(key);
        } else if (value instanceof Boolean) {
            map.putBoolean(key, (Boolean) value);
        } else if (value instanceof Integer) {
            map.putInt(key, (Integer) value);
        } else if (value instanceof Long) {
            map.putDouble(key, ((Long) value).doubleValue());
        } else if (value instanceof Double) {
            map.putDouble(key, (Double) value);
        } else if (value instanceof Number) {
            map.putDouble(key, ((Number) value).doubleValue());
        } else if (value instanceof String) {
            map.putString(key, (String) value);
        } else if (value instanceof JSONObject) {
            map.putMap(key, toWritableMap((JSONObject) value));
        } else if (value instanceof JSONArray) {
            map.putArray(key, toWritableArray((JSONArray) value));
        } else {
            map.putString(key, value.toString());
        }
    }

    private static void putArrayValue(WritableArray array, Object value) {
        if (value == null || value == JSONObject.NULL) {
            array.pushNull();
        } else if (value instanceof Boolean) {
            array.pushBoolean((Boolean) value);
        } else if (value instanceof Integer) {
            array.pushInt((Integer) value);
        } else if (value instanceof Long) {
            array.pushDouble(((Long) value).doubleValue());
        } else if (value instanceof Double) {
            array.pushDouble((Double) value);
        } else if (value instanceof Number) {
            array.pushDouble(((Number) value).doubleValue());
        } else if (value instanceof String) {
            array.pushString((String) value);
        } else if (value instanceof JSONObject) {
            array.pushMap(toWritableMap((JSONObject) value));
        } else if (value instanceof JSONArray) {
            array.pushArray(toWritableArray((JSONArray) value));
        } else {
            array.pushString(value.toString());
        }
    }

    private static byte[] readAll(InputStream inputStream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int read;
        while ((read = inputStream.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static void copy(File source, File destination) throws IOException {
        InputStream input = new FileInputStream(source);
        FileOutputStream output = new FileOutputStream(destination);
        try {
            byte[] chunk = new byte[16384];
            int read;
            while ((read = input.read(chunk)) != -1) {
                output.write(chunk, 0, read);
            }
            output.flush();
            output.getFD().sync();
        } finally {
            try {
                input.close();
            } catch (IOException ignored) {
            }
            output.close();
        }
    }
}
