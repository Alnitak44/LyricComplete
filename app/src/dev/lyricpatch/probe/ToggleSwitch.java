package dev.lyricpatch.probe;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

public final class ToggleSwitch extends View {
    public interface OnCheckedChangeListener {
        void onCheckedChanged(ToggleSwitch button, boolean isChecked);
    }

    private static final int WIDTH_DP = 50;
    private static final int HEIGHT_DP = 30;
    private static final int THUMB_DP = 24;
    private static final int PADDING_DP = 3;
    private static final int TRACK_OFF = 0xFFCFDAE8;
    private static final int TRACK_ON = 0xFF2F6FED;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private boolean checked;
    private float position;
    private ValueAnimator animator;
    private OnCheckedChangeListener listener;

    public ToggleSwitch(Context context) {
        this(context, null);
    }

    public ToggleSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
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
        setMeasuredDimension(
                resolveSize(dp(WIDTH_DP), widthMeasureSpec),
                resolveSize(dp(HEIGHT_DP), heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        float radius = height / 2f;
        trackRect.set(0f, 0f, width, height);
        trackPaint.setColor(blend(TRACK_OFF, TRACK_ON, position));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        float thumbRadius = dp(THUMB_DP) / 2f;
        float padding = dp(PADDING_DP);
        float start = padding + thumbRadius;
        float end = width - padding - thumbRadius;
        float centerX = start + (end - start) * position;
        float centerY = height / 2f;
        shadowPaint.setColor(0x240B1C38);
        canvas.drawCircle(centerX, centerY + dp(1.5f), thumbRadius, shadowPaint);
        thumbPaint.setColor(0xFFFFFFFF);
        canvas.drawCircle(centerX, centerY, thumbRadius, thumbPaint);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(checked);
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

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
