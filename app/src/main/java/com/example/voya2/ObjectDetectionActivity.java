package com.example.voya2;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.objects.DetectedObject;
import com.google.mlkit.vision.objects.ObjectDetection;
import com.google.mlkit.vision.objects.ObjectDetector;
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ObjectDetectionActivity extends AppCompatActivity {

    private static final int CAMERA_PERMISSION_REQUEST = 101;

    // Timings
    private static final int DETECTION_TIMEOUT_MS = 8000;     // Max scan time
    private static final int RESULT_HOLD_MS = 1800;           // Delay before closing
    private static final int MAX_FRAMES_WITHOUT_DETECTION = 180;

    private PreviewView previewView;
    private ExecutorService cameraExecutor;
    private ObjectDetector objectDetector;
    private Handler timeoutHandler;

    private int frameCount = 0;
    private boolean detectionCompleted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_object_detection);

        previewView = findViewById(R.id.previewView);
        cameraExecutor = Executors.newSingleThreadExecutor();
        timeoutHandler = new Handler(Looper.getMainLooper());

        Toast.makeText(this, "Analyzing what's in front of you", Toast.LENGTH_SHORT).show();

        // Global timeout
        timeoutHandler.postDelayed(() -> {
            if (!detectionCompleted) {
                finishWithResult("I don't see anything clearly in front of you.");
            }
        }, DETECTION_TIMEOUT_MS);

        ObjectDetectorOptions options =
                new ObjectDetectorOptions.Builder()
                        .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                        .enableMultipleObjects()
                        .enableClassification()
                        .build();

        objectDetector = ObjectDetection.getClient(options);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST
            );
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            @NonNull String[] permissions,
            @NonNull int[] grantResults) {

        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.length > 0 &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                finishWithResult("Camera permission was denied.");
            }
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);

        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                ImageAnalysis analysis =
                        new ImageAnalysis.Builder()
                                .setBackpressureStrategy(
                                        ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build();

                analysis.setAnalyzer(cameraExecutor, this::detectObjects);

                provider.unbindAll();
                provider.bindToLifecycle(
                        this,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                );

            } catch (Exception e) {
                finishWithResult("I couldn't open the camera.");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    @OptIn(markerClass = ExperimentalGetImage.class)
    private void detectObjects(ImageProxy imageProxy) {

        if (detectionCompleted || imageProxy.getImage() == null) {
            imageProxy.close();
            return;
        }

        frameCount++;

        InputImage image = InputImage.fromMediaImage(
                imageProxy.getImage(),
                imageProxy.getImageInfo().getRotationDegrees()
        );

        objectDetector.process(image)
                .addOnSuccessListener(objects -> {

                    Set<String> labels = new HashSet<>();

                    for (DetectedObject obj : objects) {
                        if (!obj.getLabels().isEmpty()) {
                            labels.add(obj.getLabels().get(0).getText());
                        }
                    }

                    if (!labels.isEmpty()) {

                        StringBuilder speech = new StringBuilder("I see ");
                        for (String label : labels) {
                            speech.append(label).append(", ");
                        }

                        String result =
                                speech.toString().replaceAll(", $", "");

                        timeoutHandler.postDelayed(() -> {
                            finishWithResult(result);
                        }, RESULT_HOLD_MS);

                    } else if (frameCount >= MAX_FRAMES_WITHOUT_DETECTION) {
                        finishWithResult(
                                "I don't see any recognizable objects in front of you."
                        );
                    }
                })
                .addOnCompleteListener(task -> imageProxy.close());
    }

    private void finishWithResult(String text) {
        if (detectionCompleted) return;
        detectionCompleted = true;

        timeoutHandler.removeCallbacksAndMessages(null);

        Intent i = new Intent(this, VoiceService.class);
        i.putExtra("result", text);
        ContextCompat.startForegroundService(this, i);

        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null) cameraExecutor.shutdown();
        if (timeoutHandler != null)
            timeoutHandler.removeCallbacksAndMessages(null);
    }
}
