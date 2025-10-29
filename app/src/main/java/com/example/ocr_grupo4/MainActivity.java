package com.example.ocr_grupo4;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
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
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    // Constantes de configuración y códigos de solicitud
    private static final String TAG = "MainActivityOCR";
    private static final int REQUEST_CAMERA_PERMISSION = 100;
    private static final int REQUEST_IMAGE_CAPTURE = 102;
    private static final int REQUEST_IMAGE_GALLERY = 103;

    // Vistas del layout
    private PreviewView previewView;
    private Button btnCamara, btnGaleria, btnLiveOCR;
    private TextView txtResultado;

    // Proveedor de cámara y executor para análisis en segundo plano
    private ListenableFuture<ProcessCameraProvider> cameraProviderFuture;
    private ProcessCameraProvider cameraProvider;
    private ExecutorService cameraExecutor;

    private Uri photoUri; // URI donde se guarda la foto tomada
    private boolean liveOCRActivo = false; // Bandera para OCR en vivo

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Referenciar vistas del layout
        previewView = findViewById(R.id.previewView);
        btnCamara = findViewById(R.id.btnCamara);
        btnGaleria = findViewById(R.id.btnGaleria);
        btnLiveOCR = findViewById(R.id.btnLiveOCR);
        txtResultado = findViewById(R.id.txtResultado);

        cameraExecutor = Executors.newSingleThreadExecutor(); // Hilo para análisis de imágenes (OCR) en segundo plano

        // Botón para tomar foto con cámara (modo captura estática)
        btnCamara.setOnClickListener(v -> {
            if (liveOCRActivo) { // Si OCR en vivo está activo, detenerlo antes
                stopLiveOCR();
                liveOCRActivo = false;
                btnLiveOCR.setText("Activar Live OCR");
            }
            // Verificar permiso de cámara antes de abrir intent de captura
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.CAMERA},
                        REQUEST_CAMERA_PERMISSION);
            } else {
                abrirCamaraAlto(); // Abrir cámara con alta resolución
            }
        });

        // Botón para seleccionar imagen desde la galería
        btnGaleria.setOnClickListener(v -> {
            if (liveOCRActivo) { // Detener OCR en vivo si está activo
                stopLiveOCR();
                liveOCRActivo = false;
                btnLiveOCR.setText("Activar Live OCR");
            }
            abrirGaleria(); // Abrir selector de imágenes del dispositivo
        });

        // Botón para activar/desactivar OCR en vivo usando CameraX
        btnLiveOCR.setOnClickListener(v -> {
            if (!liveOCRActivo) { // Activar OCR en vivo
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this,
                            new String[]{Manifest.permission.CAMERA},
                            REQUEST_CAMERA_PERMISSION);
                } else {
                    clearPreviewStaticImage(); // Limpiar imagen estática si la hubiera
                    startCameraX(); // Inicia cámara con análisis de frames en tiempo real
                    liveOCRActivo = true;
                    btnLiveOCR.setText("Detener Live OCR");
                }
            } else { // Desactivar OCR en vivo
                stopLiveOCR();
                liveOCRActivo = false;
                btnLiveOCR.setText("Activar Live OCR");
            }
        });
    }

    // Mostrar una imagen estática en el PreviewView
    private void mostrarImagenEnPreview(Uri uri) {
        try {
            if (cameraProvider != null) cameraProvider.unbindAll(); // Detener CameraX si estaba activo

            Bitmap bitmap = getCorrectlyOrientedBitmap(uri); // Obtener bitmap con orientación correcta
            bitmap = centerCropBitmap(bitmap, previewView.getWidth(), previewView.getHeight()); // Recortar para ajustarse al PreviewView

            BitmapDrawable drawable = new BitmapDrawable(getResources(), bitmap);
            previewView.post(() -> {
                previewView.getOverlay().clear();
                previewView.setForeground(drawable); // Colocar bitmap como overlay en el PreviewView
            });

        } catch (Exception e) {
            Log.e(TAG, "Error mostrando imagen: " + e.getMessage());
            Toast.makeText(this, "Error al mostrar imagen", Toast.LENGTH_SHORT).show();
        }
    }

    // Obtener bitmap de la URI con orientación correcta usando ExifInterface
    private Bitmap getCorrectlyOrientedBitmap(Uri uri) throws IOException {
        InputStream input = getContentResolver().openInputStream(uri);
        Bitmap bitmap = BitmapFactory.decodeStream(input);
        input.close();

        // Leer metadata de orientación
        InputStream input2 = getContentResolver().openInputStream(uri);
        ExifInterface exif = new ExifInterface(input2);
        int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        input2.close();

        int rotation = 0;
        switch (orientation) { // Determinar rotación necesaria
            case ExifInterface.ORIENTATION_ROTATE_90: rotation = 90; break;
            case ExifInterface.ORIENTATION_ROTATE_180: rotation = 180; break;
            case ExifInterface.ORIENTATION_ROTATE_270: rotation = 270; break;
        }

        if (rotation != 0) { // Rotar bitmap según Exif
            Matrix matrix = new Matrix();
            matrix.postRotate(rotation);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
        }
        return bitmap;
    }

    // Recorta un bitmap al centro para ajustarse al tamaño objetivo
    private Bitmap centerCropBitmap(Bitmap src, int targetWidth, int targetHeight) {
        if (src == null || targetWidth == 0 || targetHeight == 0) return src;

        float srcRatio = (float) src.getWidth() / src.getHeight();
        float targetRatio = (float) targetWidth / targetHeight;

        int cropWidth = src.getWidth();
        int cropHeight = src.getHeight();

        if (srcRatio > targetRatio) cropWidth = (int) (src.getHeight() * targetRatio);
        else if (srcRatio < targetRatio) cropHeight = (int) (src.getWidth() / targetRatio);

        int xOffset = (src.getWidth() - cropWidth) / 2;
        int yOffset = (src.getHeight() - cropHeight) / 2;

        Bitmap cropped = Bitmap.createBitmap(src, xOffset, yOffset, cropWidth, cropHeight);
        return Bitmap.createScaledBitmap(cropped, targetWidth, targetHeight, true);
    }

    // Limpiar cualquier imagen estática en el PreviewView
    private void clearPreviewStaticImage() {
        previewView.post(() -> {
            previewView.setForeground(null);
            previewView.getOverlay().clear();
        });
    }

    // Iniciar CameraX para OCR en vivo
    private void startCameraX() {
        clearPreviewStaticImage(); // Limpiar preview actual

        cameraProviderFuture = ProcessCameraProvider.getInstance(this);
        cameraProviderFuture.addListener(() -> {
            try {
                cameraProvider = cameraProviderFuture.get();
                cameraProvider.unbindAll(); // Desvincular cámaras existentes

                // Configurar preview de cámara
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                // Configurar análisis de imagen para OCR
                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();

                imageAnalysis.setAnalyzer(cameraExecutor, new ImageAnalysis.Analyzer() {
                    @Override
                    @ExperimentalGetImage
                    public void analyze(@NonNull ImageProxy imageProxy) {
                        try {
                            android.media.Image mediaImage = imageProxy.getImage();
                            if (mediaImage != null) {
                                InputImage inputImage = InputImage.fromMediaImage(
                                        mediaImage,
                                        imageProxy.getImageInfo().getRotationDegrees()
                                );

                                TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                                recognizer.process(inputImage)
                                        .addOnSuccessListener(visionText -> {
                                            String detected = visionText.getText();
                                            runOnUiThread(() -> txtResultado.setText(
                                                    (detected == null || detected.isEmpty()) ? "No se detectó texto" : detected
                                            ));
                                        })
                                        .addOnFailureListener(e -> Log.w(TAG, "Error OCR: " + e.getMessage()))
                                        .addOnCompleteListener(task -> imageProxy.close()); // Cerrar frame para liberar buffer
                            } else imageProxy.close();
                        } catch (Exception e) {
                            Log.e(TAG, "Exception analyze: " + e.getMessage());
                            imageProxy.close();
                        }
                    }
                });

                // Seleccionar cámara trasera
                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis);

            } catch (Exception e) {
                Log.e(TAG, "Error iniciando CameraX: " + e.getMessage());
                Toast.makeText(this, "No se pudo iniciar cámara en vivo", Toast.LENGTH_SHORT).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    // Detener OCR en vivo y liberar cámara
    private void stopLiveOCR() {
        if (cameraProvider != null) cameraProvider.unbindAll();
    }

    // Abrir cámara para tomar foto y guardar en archivo temporal
    private void abrirCamaraAlto() {
        try {
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            if (intent.resolveActivity(getPackageManager()) == null) {
                Toast.makeText(this, "No hay app de cámara instalada", Toast.LENGTH_SHORT).show();
                return;
            }

            File photoFile = crearArchivoImagen();
            if (photoFile != null) {
                photoUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photoFile);
                intent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
                intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(intent, REQUEST_IMAGE_CAPTURE);
            }
        } catch (IOException e) {
            Toast.makeText(this, "Error creando archivo: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // Crear archivo temporal para almacenar foto
    private File crearArchivoImagen() throws IOException {
        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String imageFileName = "IMG_" + timeStamp + "_";
        File storageDir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (storageDir == null) throw new IOException("No se puede acceder a storageDir");
        return File.createTempFile(imageFileName, ".jpg", storageDir);
    }

    // Abrir galería para seleccionar imagen
    private void abrirGaleria() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        startActivityForResult(intent, REQUEST_IMAGE_GALLERY);
    }

    // Procesar imagen seleccionada o tomada para OCR
    private void procesarImagenUri(Uri uri) {
        try {
            InputImage image = InputImage.fromFilePath(this, uri);
            TextRecognizer recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            recognizer.process(image)
                    .addOnSuccessListener(visionText -> {
                        String result = visionText.getText();
                        txtResultado.setText((result == null || result.isEmpty()) ? "No se detectó texto" : result);
                    })
                    .addOnFailureListener(e -> txtResultado.setText("Error OCR: " + e.getMessage()));
        } catch (Exception e) {
            txtResultado.setText("Error cargando imagen: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (resultCode == Activity.RESULT_OK) {
            Uri uri = null;
            if (requestCode == REQUEST_IMAGE_CAPTURE) uri = photoUri;
            else if (requestCode == REQUEST_IMAGE_GALLERY && data != null) uri = data.getData();

            if (uri != null) {
                mostrarImagenEnPreview(uri); // Mostrar imagen en PreviewView
                procesarImagenUri(uri); // Procesar OCR sobre la imagen
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA_PERMISSION) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && liveOCRActivo) startCameraX(); // Si se concedió permiso, iniciar OCR en vivo
            else if (!granted) Toast.makeText(this, "Permiso de cámara denegado", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraExecutor != null && !cameraExecutor.isShutdown()) cameraExecutor.shutdown(); // Cerrar executor
        if (cameraProvider != null) cameraProvider.unbindAll(); // Liberar cámara
        previewView.setForeground(null);
        previewView.getOverlay().clear();
    }
}
