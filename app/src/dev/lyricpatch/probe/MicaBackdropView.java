package dev.lyricpatch.probe;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

final class MicaBackdropView extends View {
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grainPaint = new Paint();

    MicaBackdropView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        basePaint.setDither(true);
        blobPaint.setDither(true);
        grainPaint.setShader(new BitmapShader(
                makeGrain(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width > 0 && height > 0) {
            basePaint.setShader(new LinearGradient(
                    0f, 0f, width, height,
                    new int[]{0xFFEFF5FD, 0xFFF7F1FB, 0xFFEEF7F5},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }
        canvas.drawRect(0f, 0f, width, height, basePaint);
        float span = Math.max(width, height);
        drawBlob(canvas, width * -0.08f, height * 0.02f, span * 0.62f, 0x7D2D7AF2);
        drawBlob(canvas, width * 0.96f, height * 0.14f, span * 0.55f, 0x619F7DEB);
        drawBlob(canvas, width * 0.05f, height * 0.64f, span * 0.52f, 0x4D70D5C3);
        drawBlob(canvas, width * 0.96f, height * 0.90f, span * 0.48f, 0x52FFB18A);
        canvas.drawRect(0f, 0f, width, height, grainPaint);
    }

    private void drawBlob(Canvas canvas, float cx, float cy, float radius, int color) {
        blobPaint.setShader(new RadialGradient(
                cx, cy, radius,
                new int[]{color, color & 0x00FFFFFF},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, blobPaint);
    }

    private static Bitmap makeGrain() {
        int size = 96;
        int[] pixels = new int[size * size];
        Random random = new Random(37L);
        for (int i = 0; i < pixels.length; i++) {
            int alpha = 4 + random.nextInt(7);
            int rgb = random.nextBoolean() ? 0xFFFFFF : 0x26364A;
            pixels[i] = (alpha << 24) | (rgb & 0x00FFFFFF);
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }
}
