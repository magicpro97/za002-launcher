package com.magicpro97.za002launcher;

import android.app.Activity;
import android.content.Intent;
import android.hardware.Camera;
import android.os.Bundle;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/** Java and platform classes only: the test APK does not carry the Kotlin runtime when it runs alone. */
@SuppressWarnings("deprecation")
public class CameraHolderActivity extends Activity implements SurfaceHolder.Callback {
    private Camera camera;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SurfaceView view = new SurfaceView(this);
        view.getHolder().addCallback(this);
        setContentView(view);
    }

    @Override protected void onNewIntent(Intent intent) {
        if (intent.getBooleanExtra("release", false)) release();
        if (intent.getBooleanExtra("finish", false)) finish();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        try {
            if (camera == null) camera = Camera.open(0);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
        } catch (Exception e) {
            Log.w("CameraHolder", "camera not opened", e);
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) {}

    @Override protected void onDestroy() {
        release();
        super.onDestroy();
    }

    private void release() {
        if (camera != null) camera.release();
        camera = null;
    }
}
