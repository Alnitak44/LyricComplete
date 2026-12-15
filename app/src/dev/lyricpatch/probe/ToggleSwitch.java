package dev.lyricpatch.probe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Pill-shaped switch drawn in code so the module APK keeps its no-dependency
 * build. Exposes the same listener contract as {@link android.widget.Switch}
 * for the settings screen.
 */
public final class ToggleSwitch extends View {
    public interface OnCheckedChangeListener {
        void onCheckedChanged(ToggleSwitch button, boolean isChecked);
    }

    private static final int WIDTH_DP = 52;
    private static final int HEIGHT_DP = 32;
    private static final int THUMB_DP = 24;
    private static final int PADDING_DP = 4;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private final int accentColor;
    private final int trackOffColor;
    private final int thumbOnColor;
    private final int thumbOffColor;

    private boolean checked;
    private float position;
    private ValueAnimator animator;
    private OnCheckedChangeListener listener;

    public ToggleSwitch(Context context) {
        this(context, null);
    }

    public ToggleSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
        accentColor = 0xFFFF5A4F;
        trackOffColor = 0xFF2A2E36;
        thumbOnColor = 0xFFFFFFFF;
        thumbOffColor = 0xFF8A909B;
        setClickable(true);
        setFocusable(true);
        setOnClickListener(v -> toggle());
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean value) {
        setChecked(value, false);
    }

    public void setChecked(boolean value, boolean animate) {
        if (checked != value) {
            checked = value;
            if (Build.VERSION.SDK_INT >= 30) {
                setStateDescription(checked ? "已开启" : "已关闭");
            }
            if (listener != null) {
                listener.onCheckedChanged(this, checked);
            }
        }
        float target = checked ? 1f : 0f;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate) {
            position = target;
            invalidate();
            return;
        }
        ValueAnimator running = ValueAnimator.ofFloat(position, target);
        animator = running;
        running.setDuration(180L);
        running.setInterpolator(new DecelerateInterpolator());
        running.addUpdateListener(animation -> {
            position = (Float) animation.getAnimatedValue();
            invalidate();
        });
        running.start();
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener value) {
        listener = value;
    }

    public void toggle() {
        setChecked(!checked, true);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = dp(WIDTH_DP);
        int height = dp(HEIGHT_DP);
        setMeasuredDimension(
                resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        float radius = height / 2f;
        trackRect.set(0f, 0f, width, height);
        trackPaint.setColor(blend(trackOffColor, accentColor, position));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        float thumbRadius = dp(THUMB_DP) / 2f;
        float padding = dp(PADDING_DP);
        float start = padding + thumbRadius;
        float end = width - padding - thumbRadius;
        float centerX = start + (end - start) * position;
        float centerY = height / 2f;
        thumbPaint.setColor(blend(thumbOffColor, thumbOnColor, position));
        shadowPaint.setColor(0x40000000);
        canvas.drawCircle(centerX, centerY + dp(2), thumbRadius, shadowPaint);
        canvas.drawCircle(centerX, centerY, thumbRadius, thumbPaint);
    }

    private static int blend(int from, int to, float fraction) {
        float value = Math.max(0f, Math.min(1f, fraction));
        int alpha = Math.round(lerp((from >>> 24) & 0xFF, (to >>> 24) & 0xFF, value));
        int red = Math.round(lerp((from >> 16) & 0xFF, (to >> 16) & 0xFF, value));
        int green = Math.round(lerp((from >> 8) & 0xFF, (to >> 8) & 0xFF, value));
        int blue = Math.round(lerp(from & 0xFF, to & 0xFF, value));
        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    private static float lerp(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
