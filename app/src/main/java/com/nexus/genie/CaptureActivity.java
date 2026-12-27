package com.nexus.genie;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/** Meminta izin Android untuk menangkap layar, lalu meneruskannya ke CaptureService. */
public class CaptureActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) {
            startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result == RESULT_OK && data != null) {
            startForegroundService(new Intent(this, CaptureService.class)
                    .putExtra("record", getIntent().getBooleanExtra("record", false))
                    .putExtra("code", result)
                    .putExtra("data", data));
        }
        finish();
    }
}
