package ru.mirea.orbita;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.util.Arrays;

/** Lens selection via Android's logical rear camera on devices exposing optical zoom ranges. */
final class ScannerLogicalCamera {
    interface Client {
        void frame(byte[] data, int width, int height);
        void failed();
    }

    private final CameraManager manager;
    private final String id;
    final Range<Float> range;
    final int orientation;
    final Size frameSize;
    private final Integer focusMode;
    private final boolean flashSupported;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CameraDevice device;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private ImageReader reader;
    private Surface display;
    private int generation;
    private long lastFrame;
    private float zoom = 1;
    private boolean torch;

    private ScannerLogicalCamera(CameraManager manager, String id, Range<Float> range, int orientation, Size size, Integer focusMode, boolean flashSupported) {
        this.manager = manager;
        this.id = id;
        this.range = range;
        this.orientation = orientation;
        frameSize = size;
        this.focusMode = focusMode;
        this.flashSupported = flashSupported;
    }

    static ScannerLogicalCamera find(Context context) {
        if (Build.VERSION.SDK_INT < 30) return null;
        var manager = context.getSystemService(CameraManager.class);
        try {
            ScannerLogicalCamera fallback = null;
            for (String id : manager.getCameraIdList()) {
                var camera = manager.getCameraCharacteristics(id);
                if (!Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(camera.get(CameraCharacteristics.LENS_FACING))) continue;
                var range = camera.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                var map = camera.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Integer orientation = camera.get(CameraCharacteristics.SENSOR_ORIENTATION);
                if (range == null || map == null || orientation == null) continue;
                Size[] displaySizes = map.getOutputSizes(SurfaceTexture.class);
                Size[] yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                if (displaySizes == null || yuvSizes == null) continue;
                Size size = null;
                for (Size candidate : yuvSizes) {
                    if (candidate.getWidth() * candidate.getHeight() > 1280 * 960
                        || !Arrays.asList(displaySizes).contains(candidate)) continue;
                    // Keep preview and decoder on the same aspect ratio and favor detail over VGA.
                    if (size == null || candidate.getWidth() * candidate.getHeight()
                        > size.getWidth() * size.getHeight()) size = candidate;
                }
                if (size == null) continue;
                boolean flash = Boolean.TRUE.equals(camera.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
                var candidateCamera = new ScannerLogicalCamera(manager, id, range, orientation, size,
                    continuousFocusMode(camera.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)), flash);
                boolean multiZoom = camera.getPhysicalCameraIds().size() >= 2
                    && (range.getLower() < 1 || range.getUpper() >= 2);
                if (multiZoom) return candidateCamera;
                if (fallback == null) fallback = candidateCamera;
            }
            return fallback;
        } catch (Exception ignored) {}
        return null;
    }

    boolean hasSwitchableZoom() {
        return range.getLower() < 0.95f || range.getUpper() >= 2;
    }

    private static Integer continuousFocusMode(int[] modes) {
        if (modes == null) return null;
        Integer videoMode = null;
        for (int mode : modes) {
            if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) return mode;
            if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) videoMode = mode;
        }
        return videoMode;
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    void open(SurfaceTexture texture, Client client) {
        close();
        int opened = generation;
        try {
            texture.setDefaultBufferSize(frameSize.getWidth(), frameSize.getHeight());
            display = new Surface(texture);
            reader = ImageReader.newInstance(frameSize.getWidth(), frameSize.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(images -> {
                try (var image = images.acquireLatestImage()) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (image == null || opened != generation || now - lastFrame < 130) return;
                    lastFrame = now;
                    var plane = image.getPlanes()[0];
                    var buffer = plane.getBuffer();
                    int width = image.getWidth(), height = image.getHeight();
                    int rowStride = plane.getRowStride(), pixelStride = plane.getPixelStride();
                    byte[] y = new byte[width * height];
                    if (pixelStride == 1) {
                        for (int row = 0; row < height; row++) {
                            int offset = row * rowStride;
                            if (offset >= buffer.limit()) break;
                            buffer.position(offset);
                            buffer.get(y, row * width, Math.min(width, buffer.remaining()));
                        }
                    } else {
                        for (int row = 0; row < height; row++) {
                            int rowOffset = row * rowStride;
                            for (int col = 0; col < width; col++) {
                                int index = rowOffset + col * pixelStride;
                                if (index < buffer.limit()) y[row * width + col] = buffer.get(index);
                            }
                        }
                    }
                    handler.post(() -> {
                        if (opened == generation) client.frame(y, width, height);
                    });
                } catch (RuntimeException ignored) {}
            }, handler);
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    if (opened != generation) {camera.close();return;}
                    device = camera;
                    try {
                        request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        if (focusMode != null) request.set(CaptureRequest.CONTROL_AF_MODE, focusMode);
                        request.addTarget(display);
                        request.addTarget(reader.getSurface());
                        camera.createCaptureSession(Arrays.asList(display, reader.getSurface()), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession capture) {
                                if (opened != generation) {capture.close();return;}
                                session = capture;
                                try {repeat();} catch (Exception error) {client.failed();}
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession capture) {
                                capture.close();
                                if (opened == generation) client.failed();
                            }
                        },handler);
                    } catch (Exception error) {client.failed();}
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    if (opened == generation) client.failed();
                }
                @Override public void onError(CameraDevice camera, int error) {onDisconnected(camera);}
            },handler);
        } catch (Exception error) {client.failed();}
    }

    boolean hasFlash() { return flashSupported; }
    boolean isTorchEnabled() { return torch; }
    void setTorch(boolean enabled) {
        if (!flashSupported) return;
        torch = enabled;
        try { repeat(); } catch (Exception ignored) {}
    }

    float zoom() {return zoom;}
    void zoom(float value) {
        zoom = range.clamp(value);
        try {repeat();} catch (Exception ignored) {}
    }
    private void repeat() throws android.hardware.camera2.CameraAccessException {
        if (session == null || request == null || Build.VERSION.SDK_INT < 30) return;
        request.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
        if (flashSupported) {
            request.set(CaptureRequest.FLASH_MODE,
                torch ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        }
        session.setRepeatingRequest(request.build(), null, handler);
    }

    void close() {
        generation++;
        torch = false;
        if (session != null) session.close();
        if (device != null) device.close();
        if (reader != null) reader.close();
        if (display != null) display.release();
        session = null;
        device = null;
        reader = null;
        display = null;
        request = null;
    }
}
