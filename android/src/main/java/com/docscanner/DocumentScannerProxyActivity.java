// DocumentScannerProxyActivity.java

package com.docscanner;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.mlkit.vision.documentscanner.GmsDocumentScanner;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Thin activity that owns the ML Kit scanner session and persists its result
 * to disk before finishing.
 *
 * <p>Why a proxy activity instead of letting the React Native module start the
 * scanner directly: when Android destroys the host activity (or the whole
 * process) while the scanner is in the foreground, React Native may drop the
 * {@code onActivityResult} before the module (or its JS callback) exists. By
 * persisting the pages in {@link ScanResultStore} from this activity, the scan
 * can still be recovered on the next app start.
 *
 * <p>On activity recreation (e.g. "Don't keep activities"), Android recreates
 * this activity to deliver the pending result. {@code onCreate} detects the
 * saved state and re-attaches instead of launching a second scan.
 */
public class DocumentScannerProxyActivity extends Activity {

    private static final String TAG = "DocumentScannerProxy";

    private static final int SCAN_REQUEST = 2001;

    private static final String EXTRA_OPTIONS = "com.docscanner.extra.OPTIONS";
    private static final String EXTRA_LATITUDE = "com.docscanner.extra.LATITUDE";
    private static final String EXTRA_LONGITUDE = "com.docscanner.extra.LONGITUDE";
    private static final String EXTRA_ALTITUDE = "com.docscanner.extra.ALTITUDE";
    private static final String EXTRA_ACCURACY = "com.docscanner.extra.ACCURACY";
    private static final String EXTRA_LOCATION_TIME = "com.docscanner.extra.LOCATION_TIME";

    private static final String STATE_SCAN_STARTED = "com.docscanner.state.SCAN_STARTED";

    // How long a recreated proxy waits for the pending result before giving up
    // and finishing, so a transparent activity can never block the app forever.
    private static final long RESTORED_TIMEOUT_MS = 60_000L;

    private DocumentScannerOptions options;
    private Location location;
    private boolean scanStarted;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable restoredTimeout = () -> {
        if (!isFinishing() && !ScanResultStore.resultFile(this).exists()) {
            Log.w(TAG, "Timed out waiting for a restored scan result");
            finish();
        }
    };

    public static Intent newIntent(Context context, String optionsJson, Location location) {
        Intent intent = new Intent(context, DocumentScannerProxyActivity.class);
        intent.putExtra(EXTRA_OPTIONS, optionsJson);
        if (location != null) {
            intent.putExtra(EXTRA_LATITUDE, location.getLatitude());
            intent.putExtra(EXTRA_LONGITUDE, location.getLongitude());
            intent.putExtra(EXTRA_ALTITUDE, location.getAltitude());
            intent.putExtra(EXTRA_ACCURACY, location.getAccuracy());
            intent.putExtra(EXTRA_LOCATION_TIME, location.getTime());
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        options = DocumentScannerOptions.fromJson(readOptionsJson(getIntent()));
        location = readLocation(getIntent());

        if (savedInstanceState != null) {
            scanStarted = savedInstanceState.getBoolean(STATE_SCAN_STARTED, false);
        }

        if (scanStarted) {
            // We were destroyed while ML Kit owned the scan. If the result was
            // already persisted there is nothing left to do; otherwise wait for
            // Android to deliver onActivityResult to this recreated instance.
            if (ScanResultStore.resultFile(this).exists()) {
                setResult(RESULT_OK);
                finish();
                return;
            }
            handler.postDelayed(restoredTimeout, RESTORED_TIMEOUT_MS);
            return;
        }

        scanStarted = true;
        launchScanner();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_SCAN_STARTED, scanStarted);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(restoredTimeout);
        super.onDestroy();
    }

    private void launchScanner() {
        GmsDocumentScannerOptions gmsOptions = options.buildGmsOptions();
        GmsDocumentScanner scanner = GmsDocumentScanning.getClient(gmsOptions);

        scanner.getStartScanIntent(this)
                .addOnSuccessListener(intentSender -> {
                    try {
                        startIntentSenderForResult(
                                intentSender,
                                SCAN_REQUEST,
                                null,
                                0,
                                0,
                                0
                        );
                    } catch (Exception e) {
                        fail(e);
                    }
                })
                .addOnFailureListener(this::fail);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != SCAN_REQUEST) {
            return;
        }

        handler.removeCallbacks(restoredTimeout);

        if (resultCode == RESULT_CANCELED) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        if (resultCode != RESULT_OK || data == null) {
            fail(new IllegalStateException("Scan failed"));
            return;
        }

        GmsDocumentScanningResult result = GmsDocumentScanningResult.fromActivityResultIntent(data);
        if (result == null) {
            fail(new IllegalStateException("Failed to get scan result"));
            return;
        }

        try {
            JSONObject payload = new JSONObject();
            payload.put("createdAt", System.currentTimeMillis());

            JSONArray images = new JSONArray();
            for (GmsDocumentScanningResult.Page page : result.getPages()) {
                try {
                    JSONObject image = DocumentScannerImageProcessor.processImage(
                            this,
                            page.getImageUri(),
                            options,
                            location
                    );
                    if (image != null) {
                        images.put(image);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error processing image", e);
                }
            }
            payload.put("images", images);

            if (options.includePdf && result.getPdf() != null) {
                try {
                    JSONObject pdf = DocumentScannerImageProcessor.processPdf(
                            this,
                            result.getPdf(),
                            options
                    );
                    if (pdf != null) {
                        payload.put("pdf", pdf);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error processing PDF", e);
                }
            }

            ScanResultStore.write(this, payload);
            setResult(RESULT_OK);
            finish();
        } catch (Exception e) {
            Log.e(TAG, "Error persisting scan result", e);
            fail(e);
        }
    }

    private void fail(Exception e) {
        String message = e.getMessage() != null ? e.getMessage() : "Scan failed";
        try {
            JSONObject error = new JSONObject();
            error.put("createdAt", System.currentTimeMillis());
            error.put("error", true);
            error.put("errorMessage", message);
            ScanResultStore.write(this, error);
        } catch (Exception writeError) {
            Log.e(TAG, "Error persisting scan error", writeError);
        }
        setResult(RESULT_OK);
        finish();
    }

    private static String readOptionsJson(Intent intent) {
        String json = intent != null ? intent.getStringExtra(EXTRA_OPTIONS) : null;
        return json != null ? json : "{}";
    }

    private static Location readLocation(Intent intent) {
        if (intent == null || !intent.hasExtra(EXTRA_LATITUDE)) {
            return null;
        }
        Location location = new Location("docscanner");
        location.setLatitude(intent.getDoubleExtra(EXTRA_LATITUDE, 0));
        location.setLongitude(intent.getDoubleExtra(EXTRA_LONGITUDE, 0));
        location.setAltitude(intent.getDoubleExtra(EXTRA_ALTITUDE, 0));
        location.setAccuracy(intent.getFloatExtra(EXTRA_ACCURACY, 0));
        location.setTime(intent.getLongExtra(EXTRA_LOCATION_TIME, 0));
        return location;
    }
}
