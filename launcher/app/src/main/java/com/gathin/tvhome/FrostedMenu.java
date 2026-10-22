package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.BitmapShader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;
import android.view.PixelCopy;
import android.view.View;

/** One small, blurred window snapshot per menu opening; includes TextureView video wallpapers. */
final class FrostedMenu {
    private static java.lang.ref.WeakReference<View> activePanel = new java.lang.ref.WeakReference<>(null);
    private static Bitmap snapshot;
    private static int screenWidth;
    private static int screenHeight;

    private FrostedMenu() {}

    @SuppressWarnings("deprecation")
    static void capture(Activity activity, Runnable ready) {
        View decor = activity.getWindow().getDecorView();
        if (decor.getWidth() == 0 || decor.getHeight() == 0) {
            decor.post(() -> capture(activity, ready));
            return;
        }
        int width = decor.getWidth(), height = decor.getHeight();
        Bitmap image = Bitmap.createBitmap(Math.max(1, width / 6), Math.max(1, height / 6), Bitmap.Config.ARGB_8888);
        PixelCopy.request(activity.getWindow(), image, result -> {
            snapshot = null;
            if (result == PixelCopy.SUCCESS) {
                RenderScript rs = RenderScript.create(activity);
                Allocation pixels = Allocation.createFromBitmap(rs, image);
                ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
                blur.setRadius(12f);
                blur.setInput(pixels);
                Allocation output = Allocation.createTyped(rs, pixels.getType());
                blur.forEach(output);
                output.copyTo(image);
                blur.destroy();
                pixels.destroy();
                output.destroy();
                rs.destroy();
                snapshot = image;
                screenWidth = width;
                screenHeight = height;
            }
            if (!activity.isFinishing() && !activity.isDestroyed()) ready.run();
        }, new Handler(Looper.getMainLooper()));
    }

    static void refresh(Activity activity) {
        capture(activity, () -> {
            View panel = activePanel.get();
            if (panel != null && panel.isAttachedToWindow()) apply(panel);
        });
    }

    static void apply(View panel) {
        activePanel = new java.lang.ref.WeakReference<>(panel);
        if (snapshot == null) return; // The translucent resource remains when no Home snapshot is available.
        Bitmap image = snapshot;
        float scaleX = (float) screenWidth / image.getWidth();
        float scaleY = (float) screenHeight / image.getHeight();
        float density = panel.getResources().getDisplayMetrics().density;
        panel.setBackground(new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final BitmapShader backdrop = new BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            private final Matrix matrix = new Matrix();
            private final RectF rect = new RectF();
            private final int[] position = new int[2];

            @Override public void draw(Canvas canvas) {
                panel.getLocationOnScreen(position);
                rect.set(getBounds());
                rect.inset(0.5f * density, 0.5f * density);
                float radius = 20f * density;
                matrix.setScale(scaleX, scaleY);
                matrix.postTranslate(-position[0], -position[1]);
                backdrop.setLocalMatrix(matrix);
                paint.setColor(0xFFFFFFFF);
                paint.setShader(backdrop);
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setShader(new LinearGradient(0, 0, 0, rect.bottom,
                        0x40343A43, 0x66171C24, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setShader(null);
                paint.setColor(0x40FFFFFF);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(density);
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            @Override public void getOutline(Outline outline) {
                outline.setRoundRect(getBounds(), 20f * density);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter filter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
    }
}
