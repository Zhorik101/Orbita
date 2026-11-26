package ru.mirea.orbita;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SuppressWarnings("deprecation")
public final class AttendanceScannerActivity extends Activity implements SurfaceHolder.Callback {
    private static final int CAMERA_PERMISSION = 310;
    private static final int PICK_SCANNER_IMAGE = 311;
    private static final int PICK_GALLERY_QR = 312;
    private static final String INITIAL_HINT = "Наведи камеру на QR-код посещения Пульса";

    private final QRCodeReader reader = new QRCodeReader();
    private final Map<DecodeHintType, Object> decodeHints = createDecodeHints();
    private final ExecutorService decodeExecutor = Executors.newSingleThreadExecutor();
    private volatile boolean decodeBusy;

    private CustomColors.ThemePalette palette;
    private Camera camera;
    private SurfaceView preview;
    private TextureView logicalPreview;
    private ScannerLogicalCamera logicalCamera;
    private FrameLayout cameraFrame;
    private boolean logicalRunning;
    private int displayedWidth, displayedHeight;
    private ScannerPreviewGeometry.TextureTransform logicalTransform;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            var display = logicalPreview != null ? logicalPreview.getDisplay() : null;
            if (display != null && display.getDisplayId() == id) fitPreview();
        }
    };

    private TextView hint;
    private final List<Integer> rearCameras = new ArrayList<>();
    private int selectedCamera;
    private int zoomIndex;
    private Button torchButton, cameraSwitch, galleryButton, permissionAction;
    private View finder;
    private LinearLayout topBarWrap, bottomDockWrap, permissionCard;
    private ImageView scannerImage;
    private ValueAnimator scanAnimator;
    private float scanBeamProgress = -1f;
    private boolean cameraTorchSupported, torchEnabled;
    private List<Integer> zoomRatios;
    private Camera.Size frameSize;
    private boolean rotatedPreview;
    private float pinchTarget = 100;
    private boolean resumed, scanAccepted;
    private boolean surfaceReady;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        palette = CustomColors.ThemePalette.resolve(getIntent(), getSharedPreferences("orbita", MODE_PRIVATE));

        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(params);
            getWindow().setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(palette.bg);

        cameraFrame = new FrameLayout(this);
        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        cameraFrame.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        logicalPreview = new TextureView(this);
        if (logicalCamera == null) logicalCamera = ScannerLogicalCamera.find(this);
        logicalPreview.setVisibility(logicalCamera == null ? View.GONE : View.VISIBLE);
        if (logicalCamera != null) preview.setVisibility(View.GONE);
        cameraFrame.addView(logicalPreview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        logicalPreview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) { startPreview(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { fitPreview(); }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) { if (logicalRunning) stopPreview(); return true; }
        });
        cameraFrame.addOnLayoutChangeListener((view, left, top, right, bottom, ol, ot, or, ob) -> {
            if (right - left != or - ol || bottom - top != ob - ot) fitPreview();
        });

        finder = new View(this) {
            private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                float size = finderSize();
                float x = (getWidth() - size) / 2f;
                float y = (getHeight() - size) / 2f;
                RectF target = new RectF(x, y, x + size, y + size);
                float radius = dp(22);

                canvas.save();
                Path window = new Path();
                window.addRoundRect(target, radius, radius, Path.Direction.CW);
                canvas.clipOutPath(window);
                canvas.drawColor(0x8206080f);
                canvas.restore();

                float cornerLen = Math.min(dp(34), size * .20f);
                int accentColor = palette.scannerAccent;

                glowPaint.setStyle(Paint.Style.STROKE);
                glowPaint.setStrokeCap(Paint.Cap.ROUND);
                glowPaint.setStrokeWidth(dp(8));
                glowPaint.setColor(palette.withAlpha(accentColor, 58));

                cornerPaint.setStyle(Paint.Style.STROKE);
                cornerPaint.setStrokeCap(Paint.Cap.ROUND);
                cornerPaint.setStrokeWidth(dp(3.5f));
                cornerPaint.setColor(accentColor);

                Path corners = buildCornerGuides(target, radius, cornerLen);
                canvas.drawPath(corners, glowPaint);
                canvas.drawPath(corners, cornerPaint);

                if (scanBeamProgress >= 0f) {
                    float inset = dp(18);
                    float beamY = target.top + inset + (target.height() - inset * 2f) * scanBeamProgress;
                    beamPaint.setStyle(Paint.Style.STROKE);
                    beamPaint.setStrokeCap(Paint.Cap.ROUND);
                    beamPaint.setStrokeWidth(dp(2));
                    beamPaint.setColor(palette.withAlpha(accentColor, 175));
                    canvas.drawLine(target.left + inset, beamY, target.right - inset, beamY, beamPaint);
                }
            }
        };
        cameraFrame.addView(finder, new FrameLayout.LayoutParams(-1, -1));

        ScaleGestureDetector pinch = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                if (logicalRunning) { pinchTarget = logicalCamera.zoom(); return true; }
                if (zoomRatios == null) return false;
                pinchTarget = zoomRatios.get(zoomIndex);
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                if (logicalRunning) {
                    pinchTarget = logicalCamera.range.clamp(pinchTarget * detector.getScaleFactor());
                    logicalCamera.zoom(pinchTarget);
                    updateCameraLabel();
                    return true;
                }
                if (zoomRatios == null || camera == null) return false;
                pinchTarget = Math.max(100, Math.min(zoomRatios.get(zoomRatios.size() - 1),
                    pinchTarget * detector.getScaleFactor()));
                int nearest = 0;
                for (int i = 1; i < zoomRatios.size(); i++) {
                    if (Math.abs(zoomRatios.get(i) - pinchTarget) < Math.abs(zoomRatios.get(nearest) - pinchTarget)) nearest = i;
                }
                applyZoom(nearest);
                return true;
            }
        });
        finder.setOnTouchListener((view, event) -> {
            pinch.onTouchEvent(event);
            return true;
        });
        root.addView(cameraFrame, new FrameLayout.LayoutParams(-1, -1));

        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int id = 0; id < Camera.getNumberOfCameras(); id++) {
            Camera.getCameraInfo(id, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) rearCameras.add(id);
        }

        // Top floating glass bar
        topBarWrap = new LinearLayout(this);
        topBarWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(8), dp(6), dp(10), dp(6));
        topBar.setBackground(glassPill(0xcc12151f, palette.withAlpha(Color.WHITE, 46), 24));

        Button close = iconPillButton("‹", "Закрыть сканер", view -> finish());
        close.setTextSize(22);
        topBar.addView(close, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView title = new TextView(this);
        title.setText("QR посещения");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(6), 0, dp(6), 0);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        Button decorButton = iconPillButton("✦", "Оформление сканера", view -> chooseScannerImage());
        decorButton.setTextSize(16);
        topBar.addView(decorButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        topBarWrap.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        var topParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        root.addView(topBarWrap, topParams);

        // Decorative image pinned subtly above bottom capsule when enabled
        scannerImage = new ImageView(this);
        scannerImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        scannerImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var imagePosition = new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.BOTTOM | Gravity.END);
        imagePosition.setMargins(dp(12), dp(12), dp(18), dp(156));
        root.addView(scannerImage, imagePosition);
        showScannerImage();

        // Bottom floating dock (permission banner + hint pill + frosted controls)
        bottomDockWrap = new LinearLayout(this);
        bottomDockWrap.setOrientation(LinearLayout.VERTICAL);
        bottomDockWrap.setGravity(Gravity.CENTER_HORIZONTAL);

        permissionCard = new LinearLayout(this);
        permissionCard.setOrientation(LinearLayout.VERTICAL);
        permissionCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        permissionCard.setBackground(glassPill(0xe6141722, palette.withAlpha(palette.scannerAccent, 120), 22));
        TextView permCopy = new TextView(this);
        permCopy.setText("Нужен доступ к камере для сканирования, либо выбери QR из галереи.");
        permCopy.setTextColor(Color.WHITE);
        permCopy.setTextSize(14);
        permCopy.setGravity(Gravity.CENTER);
        permissionCard.addView(permCopy);

        permissionAction = new Button(this);
        permissionAction.setAllCaps(false);
        permissionAction.setText("Разрешить камеру");
        permissionAction.setTextColor(palette.onAccent);
        permissionAction.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        permissionAction.setBackground(glassPill(palette.accent, Color.TRANSPARENT, 16));
        permissionAction.setOnClickListener(view -> {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            } else {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
            }
        });
        var permBtnLp = new LinearLayout.LayoutParams(-1, dp(44));
        permBtnLp.topMargin = dp(10);
        permissionCard.addView(permissionAction, permBtnLp);
        permissionCard.setVisibility(View.GONE);
        var permCardLp = new LinearLayout.LayoutParams(-1, -2);
        permCardLp.bottomMargin = dp(10);
        bottomDockWrap.addView(permissionCard, permCardLp);

        hint = new TextView(this);
        hint.setText(INITIAL_HINT);
        hint.setGravity(Gravity.CENTER);
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(13);
        hint.setPadding(dp(14), dp(8), dp(14), dp(8));
        hint.setBackground(glassPill(0xc211141d, palette.withAlpha(Color.WHITE, 42), 18));
        var hintLp = new LinearLayout.LayoutParams(-2, -2);
        hintLp.bottomMargin = dp(10);
        bottomDockWrap.addView(hint, hintLp);

        LinearLayout actionCapsule = new LinearLayout(this);
        actionCapsule.setOrientation(LinearLayout.HORIZONTAL);
        actionCapsule.setGravity(Gravity.CENTER_VERTICAL);
        actionCapsule.setPadding(dp(6), dp(6), dp(6), dp(6));
        actionCapsule.setBackground(glassPill(0xd612151f, palette.withAlpha(Color.WHITE, 48), 26));

        torchButton = controlCapsuleButton("Фонарик", view -> toggleTorch());
        torchButton.setVisibility(logicalCamera != null && logicalCamera.hasFlash() ? View.VISIBLE : View.GONE);
        actionCapsule.addView(torchButton, new LinearLayout.LayoutParams(0, dp(46), 1));

        cameraSwitch = controlCapsuleButton("1×", view -> switchCamera());
        cameraSwitch.setContentDescription("Переключить модуль камеры");
        cameraSwitch.setVisibility((logicalCamera != null && logicalCamera.hasSwitchableZoom())
            || (logicalCamera == null && rearCameras.size() > 1) ? View.VISIBLE : View.GONE);
        updateCameraLabel();
        actionCapsule.addView(cameraSwitch, new LinearLayout.LayoutParams(0, dp(46), 1));

        galleryButton = controlCapsuleButton("Из галереи", view -> pickQrFromGallery());
        actionCapsule.addView(galleryButton, new LinearLayout.LayoutParams(0, dp(46), 1));

        bottomDockWrap.addView(actionCapsule, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottomDockWrap, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        applySafeInsets();
        setContentView(root);
        setupScanAnimator();
        updateTorchButton();

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionCard.setVisibility(View.VISIBLE);
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    private void applySafeInsets() {
        topBarWrap.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int left = insets.getSystemWindowInsetLeft();
            int right = insets.getSystemWindowInsetRight();
            view.setPadding(left + dp(14), top + dp(10), right + dp(14), dp(8));
            return insets;
        });
        bottomDockWrap.setOnApplyWindowInsetsListener((view, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();
            int left = insets.getSystemWindowInsetLeft();
            int right = insets.getSystemWindowInsetRight();
            view.setPadding(left + dp(14), dp(8), right + dp(14), bottom + dp(14));
            if (scannerImage != null && scannerImage.getLayoutParams() instanceof FrameLayout.LayoutParams lp) {
                lp.bottomMargin = bottom + dp(156);
                scannerImage.setLayoutParams(lp);
            }
            return insets;
        });
    }

    private void setupScanAnimator() {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            scanBeamProgress = -1f;
            return;
        }
        scanAnimator = ValueAnimator.ofFloat(0f, 1f);
        scanAnimator.setDuration(1900);
        scanAnimator.setRepeatCount(ValueAnimator.INFINITE);
        scanAnimator.setRepeatMode(ValueAnimator.REVERSE);
        scanAnimator.setInterpolator(new LinearInterpolator());
        scanAnimator.addUpdateListener(anim -> {
            scanBeamProgress = (float) anim.getAnimatedValue();
            if (finder != null) finder.invalidate();
        });
    }

    private Path buildCornerGuides(RectF rect, float radius, float len) {
        Path path = new Path();
        float d = radius * 2f;
        // Top-left
        path.moveTo(rect.left, rect.top + len);
        path.lineTo(rect.left, rect.top + radius);
        path.arcTo(new RectF(rect.left, rect.top, rect.left + d, rect.top + d), 180, 90, false);
        path.lineTo(rect.left + len, rect.top);
        // Top-right
        path.moveTo(rect.right - len, rect.top);
        path.lineTo(rect.right - radius, rect.top);
        path.arcTo(new RectF(rect.right - d, rect.top, rect.right, rect.top + d), 270, 90, false);
        path.lineTo(rect.right, rect.top + len);
        // Bottom-right
        path.moveTo(rect.right, rect.bottom - len);
        path.lineTo(rect.right, rect.bottom - radius);
        path.arcTo(new RectF(rect.right - d, rect.bottom - d, rect.right, rect.bottom), 0, 90, false);
        path.lineTo(rect.right - len, rect.bottom);
        // Bottom-left
        path.moveTo(rect.left + len, rect.bottom);
        path.lineTo(rect.left + radius, rect.bottom);
        path.arcTo(new RectF(rect.left, rect.bottom - d, rect.left + d, rect.bottom), 90, 90, false);
        path.lineTo(rect.left, rect.bottom - len);
        return path;
    }

    private GradientDrawable glassPill(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (stroke != Color.TRANSPARENT) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private Button iconPillButton(String label, String description, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(label);
        button.setContentDescription(description);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setBackground(glassPill(palette.withAlpha(Color.WHITE, 26), Color.TRANSPARENT, 18));
        button.setPadding(0, 0, 0, 0);
        button.setOnClickListener(click);
        return button;
    }

    private Button controlCapsuleButton(String label, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setSingleLine(true);
        button.setTextColor(Color.WHITE);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setOnClickListener(click);
        return button;
    }

    private void chooseScannerImage() {
        new AlertDialog.Builder(this).setTitle("Оформление сканера")
            .setItems(new String[]{"Выбрать картинку", "Убрать картинку"}, (dialog, which) -> {
                if (which == 1) {
                    saveScannerImage(null);
                    return;
                }
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(pick, PICK_SCANNER_IMAGE);
            }).show();
    }

    private void pickQrFromGallery() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(pick, PICK_GALLERY_QR);
        } catch (Exception ignored) {
            setHint("Не удалось открыть галерею", true);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_SCANNER_IMAGE) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                saveScannerImage(uri);
            } catch (SecurityException ignored) {
                setHint("Не удалось открыть картинку", true);
            }
            return;
        }
        if (request == PICK_GALLERY_QR) {
            decodeGalleryImage(uri);
        }
    }

    private void decodeGalleryImage(Uri uri) {
        setHint("Ищем QR-код на изображении…", false);
        decodeExecutor.execute(() -> {
            try {
                var bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (var in = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, bounds);
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    runOnUiThread(() -> setHint("Не удалось прочитать изображение", true));
                    return;
                }
                var opts = new BitmapFactory.Options();
                opts.inSampleSize = 1;
                while (Math.max(bounds.outWidth, bounds.outHeight) / opts.inSampleSize > 1600) opts.inSampleSize *= 2;
                Bitmap bitmap;
                try (var in = getContentResolver().openInputStream(uri)) {
                    bitmap = BitmapFactory.decodeStream(in, null, opts);
                }
                if (bitmap == null) {
                    runOnUiThread(() -> setHint("Не удалось прочитать изображение", true));
                    return;
                }
                int w = bitmap.getWidth(), h = bitmap.getHeight();
                int[] pixels = new int[w * h];
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
                bitmap.recycle();
                var source = new RGBLuminanceSource(w, h, pixels);
                String decoded = decodeLuminanceSource(source);
                handleDecodedString(decoded);
            } catch (ReaderException notFound) {
                runOnUiThread(() -> setHint("QR-код на изображении не найден", true));
            } catch (Exception failed) {
                runOnUiThread(() -> setHint("Не удалось открыть изображение", true));
            } finally {
                reader.reset();
            }
        });
    }

    private void saveScannerImage(Uri uri) {
        var prefs = getSharedPreferences("orbita", MODE_PRIVATE);
        String previous = prefs.getString("scanner_image_uri", "");
        String next = uri == null ? "" : uri.toString();
        if (!previous.isEmpty() && !previous.equals(next)) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {}
        }
        prefs.edit().putString("scanner_image_uri", next).apply();
        showScannerImage();
    }

    private void showScannerImage() {
        String saved = getSharedPreferences("orbita", MODE_PRIVATE).getString("scanner_image_uri", "");
        scannerImage.setImageDrawable(null);
        scannerImage.setVisibility(View.GONE);
        if (saved.isEmpty()) return;
        Uri uri = Uri.parse(saved);
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try {
            try (var in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, options);
            }
            if (options.outWidth <= 0 || options.outHeight <= 0) return;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 512) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            try (var in = getContentResolver().openInputStream(uri)) {
                var bitmap = BitmapFactory.decodeStream(in, null, options);
                if (bitmap == null) return;
                scannerImage.setImageBitmap(bitmap);
                scannerImage.setVisibility(View.VISIBLE);
            }
        } catch (IOException | SecurityException ignored) {}
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        getSystemService(DisplayManager.class).registerDisplayListener(displayListener, null);
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            permissionCard.setVisibility(View.GONE);
        }
        if (scanAnimator != null && !scanAnimator.isRunning()) scanAnimator.start();
        startPreview();
    }

    @Override protected void onPause() {
        resumed = false;
        getSystemService(DisplayManager.class).unregisterDisplayListener(displayListener);
        if (scanAnimator != null && scanAnimator.isRunning()) scanAnimator.cancel();
        stopPreview();
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != CAMERA_PERMISSION) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            permissionCard.setVisibility(View.GONE);
            startPreview();
        } else {
            setHint("Для сканирования QR нужен доступ к камере.", true);
            permissionCard.setVisibility(View.VISIBLE);
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        startPreview();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        stopPreview();
    }

    private void startPreview() {
        if (!resumed || scanAccepted || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (logicalCamera != null) {
            if (logicalRunning || !logicalPreview.isAvailable()) return;
            logicalRunning = true;
            torchEnabled = false;
            updateTorchButton();
            fitPreview();
            logicalCamera.open(logicalPreview.getSurfaceTexture(), new ScannerLogicalCamera.Client() {
                @Override public void frame(byte[] data, int width, int height) { decodeFrame(data, width, height); }
                @Override public void failed() {
                    stopPreview();
                    logicalCamera = null;
                    logicalPreview.setVisibility(View.GONE);
                    preview.setVisibility(View.VISIBLE);
                    cameraSwitch.setVisibility(rearCameras.size() > 1 ? View.VISIBLE : View.GONE);
                    updateCameraLabel();
                    startPreview();
                }
            });
            return;
        }
        if (!surfaceReady || camera != null) return;
        if (rearCameras.isEmpty()) {
            setHint("На устройстве нет задней камеры", true);
            return;
        }
        int rear = rearCameras.get(selectedCamera);
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(rear, info);
        try {
            camera = Camera.open(rear);
            Camera.Parameters parameters = camera.getParameters();
            List<Camera.Size> sizes = parameters.getSupportedPreviewSizes();
            Camera.Size size = parameters.getPreviewSize();
            long distance = Long.MAX_VALUE;
            for (Camera.Size candidate : sizes) {
                long next = Math.abs((long) candidate.width * candidate.height - 1280L * 960);
                if (next >= distance) continue;
                size = candidate;
                distance = next;
            }
            parameters.setPreviewSize(size.width, size.height);
            if (parameters.getSupportedFocusModes() != null
                && parameters.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                parameters.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            cameraTorchSupported = parameters.getSupportedFlashModes() != null
                && parameters.getSupportedFlashModes().contains(Camera.Parameters.FLASH_MODE_TORCH);
            torchEnabled = false;
            torchButton.setVisibility(cameraTorchSupported ? View.VISIBLE : View.GONE);
            updateTorchButton();
            camera.setParameters(parameters);
            frameSize = size;
            int displayDegrees = displayRotationDegrees(preview.getDisplay());
            int displayOrientation = (info.orientation - displayDegrees + 360) % 360;
            rotatedPreview = displayOrientation % 180 != 0;
            fitPreview();
            camera.setDisplayOrientation(displayOrientation);
            zoomRatios = parameters.isZoomSupported() ? parameters.getZoomRatios() : null;
            zoomIndex = zoomRatios == null ? 0 : parameters.getZoom();
            camera.setPreviewDisplay(preview.getHolder());
            camera.startPreview();
            setHint(INITIAL_HINT, false);
            camera.setOneShotPreviewCallback(this::scanFrame);
        } catch (IOException | RuntimeException error) {
            stopPreview();
            setHint("Камеру не удалось открыть. Закрой другие приложения.", true);
        }
    }

    private void toggleTorch() {
        if (logicalRunning && logicalCamera != null) {
            if (!logicalCamera.hasFlash()) return;
            torchEnabled = !torchEnabled;
            logicalCamera.setTorch(torchEnabled);
            updateTorchButton();
            return;
        }
        if (camera != null && cameraTorchSupported) {
            try {
                Camera.Parameters params = camera.getParameters();
                boolean next = !torchEnabled;
                params.setFlashMode(next ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
                camera.setParameters(params);
                torchEnabled = next;
                updateTorchButton();
            } catch (RuntimeException ignored) {}
        }
    }

    private void updateTorchButton() {
        if (torchButton == null) return;
        torchButton.setText(torchEnabled ? "Свет вкл" : "Фонарик");
        if (torchEnabled) {
            torchButton.setBackground(glassPill(palette.accent, Color.TRANSPARENT, 20));
            torchButton.setTextColor(palette.onAccent);
        } else {
            torchButton.setBackgroundColor(Color.TRANSPARENT);
            torchButton.setTextColor(Color.WHITE);
        }
    }

    private void fitPreview() {
        if (cameraFrame == null || cameraFrame.getWidth() <= 0 || cameraFrame.getHeight() <= 0) return;
        if (logicalCamera == null) {
            if (frameSize == null) return;
            var size = ScannerPreviewGeometry.cover(frameSize.width, frameSize.height,
                cameraFrame.getWidth(), cameraFrame.getHeight(), rotatedPreview);
            displayedWidth = size.width();
            displayedHeight = size.height();
            preview.setLayoutParams(new FrameLayout.LayoutParams(displayedWidth, displayedHeight, Gravity.CENTER));
            return;
        }

        int width = logicalPreview.getWidth(), height = logicalPreview.getHeight();
        var display = logicalPreview.getDisplay();
        if (width <= 0 || height <= 0 || display == null) return;
        int displayDegrees = displayRotationDegrees(display);
        var frame = logicalCamera.frameSize;
        logicalTransform = ScannerPreviewGeometry.textureTransform(frame.getWidth(), frame.getHeight(),
            width, height, logicalCamera.orientation, displayDegrees);
        Matrix matrix = new Matrix();
        matrix.setScale(logicalTransform.scaleX(), logicalTransform.scaleY(), width / 2f, height / 2f);
        matrix.postRotate(logicalTransform.rotation(), width / 2f, height / 2f);
        logicalPreview.setTransform(matrix);
    }

    private void switchCamera() {
        if (logicalCamera != null) {
            float wide = logicalCamera.range.getLower();
            float current = logicalCamera.zoom();
            float next = current < 0.95f ? 1 : current < 1.95f && logicalCamera.range.getUpper() >= 2
                ? 2 : wide < 1 ? wide : 1;
            logicalCamera.zoom(next);
            updateCameraLabel();
            return;
        }
        if (rearCameras.size() < 2) return;
        int previous = selectedCamera;
        selectedCamera = (selectedCamera + 1) % rearCameras.size();
        stopPreview();
        startPreview();
        if (camera == null && resumed && surfaceReady
            && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            selectedCamera = previous;
            startPreview();
            setHint("Этот модуль камеры сейчас недоступен", true);
        }
        updateCameraLabel();
    }

    private void updateCameraLabel() {
        if (cameraSwitch == null) return;
        if (logicalCamera != null) {
            float zoom = logicalCamera.zoom();
            if (zoom < 0.95f) cameraSwitch.setText(String.format(java.util.Locale.US, "%.1f×", zoom));
            else if (zoom >= 1.95f) cameraSwitch.setText(String.format(java.util.Locale.US, "%.0f×", zoom));
            else cameraSwitch.setText("1×");
        } else {
            cameraSwitch.setText("Камера " + (selectedCamera + 1) + "/" + rearCameras.size());
        }
    }

    private void applyZoom(int index) {
        if (camera == null || zoomIndex == index) return;
        try {
            Camera.Parameters settings = camera.getParameters();
            settings.setZoom(index);
            camera.setParameters(settings);
            zoomIndex = index;
        } catch (RuntimeException ignored) {}
    }

    private void scanFrame(byte[] data, Camera source) {
        if (camera != source) return;
        decodeFrame(data, frameSize.width, frameSize.height);
        preview.postDelayed(() -> {
            if (camera == source) source.setOneShotPreviewCallback(this::scanFrame);
        }, 130);
    }

    private void decodeFrame(byte[] data, int width, int height) {
        if (!resumed || scanAccepted || decodeBusy) return;
        boolean logical = logicalRunning;
        var transform = logicalTransform;
        int dispWidth = displayedWidth, dispHeight = displayedHeight;
        boolean rot = rotatedPreview;
        boolean geometryReady = logical ? transform != null : dispWidth > 0 && dispHeight > 0;
        if (data == null || data.length < width * height || !geometryReady) return;
        float target = finderSize();
        var crop = logical ? transform.crop(width, height, target)
            : ScannerPreviewGeometry.crop(width, height,
            new ScannerPreviewGeometry.Size(dispWidth, dispHeight), target, rot);
        int cropWidth = crop.width(), cropHeight = crop.height();
        decodeBusy = true;
        try {
            decodeExecutor.execute(() -> {
                try {
                    if (!resumed || scanAccepted) return;
                    var frame = new PlanarYUVLuminanceSource(data, width, height,
                        (width - cropWidth) / 2, (height - cropHeight) / 2, cropWidth, cropHeight, false);
                    String decoded = decodeLuminanceSource(frame);
                    handleDecodedString(decoded);
                } catch (ReaderException ignored) {
                    // Wait for the next clear frame.
                } finally {
                    reader.reset();
                    decodeBusy = false;
                }
            });
        } catch (RuntimeException rejected) {
            decodeBusy = false;
        }
    }

    private void handleDecodedString(String decoded) {
        String trimmed = decoded == null ? "" : decoded.trim();
        if (trimmed.isEmpty()) return;
        if (MireaAcademicApi.attendanceToken(trimmed) != null) {
            Uri link = Uri.parse(trimmed);
            runOnUiThread(() -> {
                if (scanAccepted || isFinishing() || isDestroyed()) return;
                scanAccepted = true;
                stopPreview();
                Intent confirm = new Intent(this, PulseGradesActivity.class)
                    .setData(link)
                    .putExtra("background", palette.bg);
                String themeJson = getIntent().getStringExtra("theme");
                if (themeJson != null && !themeJson.isEmpty()) confirm.putExtra("theme", themeJson);
                startActivity(confirm);
                finish();
            });
            return;
        }
        runOnUiThread(() -> {
            if (!scanAccepted && !isFinishing() && !isDestroyed()) {
                setHint("Это не QR-код посещения МИРЭА", true);
            }
        });
    }

    private String decodeLuminanceSource(com.google.zxing.LuminanceSource frame) throws ReaderException {
        try {
            return reader.decode(new BinaryBitmap(new HybridBinarizer(frame)), decodeHints).getText();
        } catch (ReaderException first) {
            reader.reset();
            try {
                return reader.decode(new BinaryBitmap(new GlobalHistogramBinarizer(frame)), decodeHints).getText();
            } catch (ReaderException second) {
                reader.reset();
                return reader.decode(new BinaryBitmap(new HybridBinarizer(frame.invert())), decodeHints).getText();
            }
        }
    }

    private void setHint(String text, boolean warning) {
        if (hint == null) return;
        hint.setText(text);
        int stroke = warning ? palette.withAlpha(palette.warning, 160) : palette.withAlpha(Color.WHITE, 42);
        hint.setBackground(glassPill(0xc211141d, stroke, 18));
    }

    private static Map<DecodeHintType, Object> createDecodeHints() {
        var hints = new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        return hints;
    }

    private static int displayRotationDegrees(android.view.Display display) {
        if (display == null) return 0;
        return switch (display.getRotation()) {
            case Surface.ROTATION_90 -> 90;
            case Surface.ROTATION_180 -> 180;
            case Surface.ROTATION_270 -> 270;
            default -> 0;
        };
    }

    @Override protected void onDestroy() {
        stopPreview();
        if (scanAnimator != null) scanAnimator.cancel();
        decodeExecutor.shutdownNow();
        super.onDestroy();
    }

    private void stopPreview() {
        torchEnabled = false;
        updateTorchButton();
        if (logicalCamera != null && logicalRunning) logicalCamera.close();
        logicalRunning = false;
        logicalTransform = null;
        Camera active = camera;
        camera = null;
        if (active != null) active.release();
    }

    private float finderSize() {
        return Math.min(dp(290), Math.min(finder.getWidth(), finder.getHeight()) * .70f);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
