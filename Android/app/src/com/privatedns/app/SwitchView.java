package com.privatedns.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

public class SwitchView extends View {
    private ValueAnimator animator;
    private boolean checked;
    private boolean busy;
    private final int colorOff;
    private final int colorOn;
    private final float density;
    private final Paint knobPaint;
    private final Paint spinnerPaint;
    private final RectF spinnerRect;
    private float position;
    private boolean pressed;
    private final Paint shadowPaint;
    private final Paint trackPaint;

    public SwitchView(Context context) {
        super(context);
        this.trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        this.knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        this.shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        this.spinnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        this.spinnerRect = new RectF();
        this.colorOff = Color.parseColor("#D8D8DD");
        this.colorOn = Color.parseColor("#34C759");
        this.density = getResources().getDisplayMetrics().density;
        this.knobPaint.setColor(-1);
        this.shadowPaint.setColor(637534208);
        this.spinnerPaint.setColor(Color.parseColor("#3A3A3C"));
        this.spinnerPaint.setStyle(Paint.Style.STROKE);
        this.spinnerPaint.setStrokeWidth(dp(2.0f));
        this.spinnerPaint.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setFocusable(true);
        setContentDescription("Private DNS off");
    }

    private float dp(float value) {
        return value * this.density;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(dp(64.0f)), Math.round(dp(38.0f)));
    }

    public boolean isChecked() {
        return this.checked;
    }

    public void setBusy(boolean value) {
        if (this.busy == value) {
            return;
        }
        this.busy = value;
        invalidate();
    }

    public void setChecked(boolean value, boolean animate) {
        if (this.checked == value) {
            return;
        }
        this.checked = value;
        setContentDescription(value ? "Private DNS on" : "Private DNS off");
        float target = value ? 1.0f : 0.0f;
        ValueAnimator running = this.animator;
        if (running != null) {
            running.cancel();
        }
        if (!animate) {
            this.position = target;
            invalidate();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(this.position, target);
        this.animator = animator;
        animator.setDuration(200L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                SwitchView.this.position = (Float) animation.getAnimatedValue();
                SwitchView.this.invalidate();
            }
        });
        animator.start();
    }

    private int blend(int from, int to, float amount) {
        return Color.rgb(
                (int) (Color.red(from) + ((Color.red(to) - Color.red(from)) * amount)),
                (int) (Color.green(from) + ((Color.green(to) - Color.green(from)) * amount)),
                (int) (Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * amount)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        float centerY = height / 2.0f;
        this.trackPaint.setColor(blend(this.colorOff, this.colorOn, this.position));
        canvas.drawRoundRect(0.0f, 0.0f, width, height, centerY, centerY, this.trackPaint);

        float knobRadius = centerY - dp(4.0f);
        float knobX = dp(4.0f) + knobRadius + (((width - (dp(4.0f) * 2.0f)) - (2.0f * knobRadius)) * this.position);
        canvas.drawCircle(knobX, dp(1.5f) + centerY, dp(0.5f) + knobRadius, this.shadowPaint);
        canvas.drawCircle(knobX, centerY, knobRadius, this.knobPaint);

        if (this.busy) {
            float radius = dp(7.0f);
            this.spinnerRect.set(knobX - radius, centerY - radius, knobX + radius, centerY + radius);
            float angle = (System.currentTimeMillis() % 700L) / 700.0f * 360.0f;
            canvas.drawArc(this.spinnerRect, angle, 260.0f, false, this.spinnerPaint);
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                this.pressed = true;
                setPressed(true);
                return true;
            case MotionEvent.ACTION_UP:
                boolean wasPressed = this.pressed;
                this.pressed = false;
                setPressed(false);
                if (wasPressed) {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                boolean inside = event.getX() >= 0.0f && event.getX() <= getWidth() && event.getY() >= 0.0f && event.getY() <= getHeight();
                if (this.pressed != inside) {
                    this.pressed = inside;
                    setPressed(inside);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                this.pressed = false;
                setPressed(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(this.checked);
        info.setText("Private DNS");
    }
}
