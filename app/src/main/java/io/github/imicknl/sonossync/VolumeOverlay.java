package io.github.imicknl.sonossync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * Small volume pill in the top-right corner, drawn as an accessibility overlay so it needs no
 * SYSTEM_ALERT_WINDOW grant and stays above video. Main thread only.
 */
final class VolumeOverlay {
    private static final long VISIBLE_MS = 1500;
    private static final long WARNING_MS = 4000;
    private static final long FADE_IN_MS = 80;
    private static final long FADE_OUT_MS = 250;

    private final WindowManager windows;
    private final Pill pill;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::fadeOut;

    VolumeOverlay(Context context) {
        windows = context.getSystemService(WindowManager.class);
        pill = new Pill(context);
        float dp = context.getResources().getDisplayMetrics().density;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Math.round(320 * dp), Math.round(44 * dp),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = Math.round(32 * dp);
        lp.y = Math.round(28 * dp);
        lp.setTitle("SonosVolume");
        pill.setAlpha(0f);
        pill.setVisibility(View.GONE);
        windows.addView(pill, lp);
    }

    void showVolume(int volume, boolean muted) {
        pill.set(volume, muted, null, false);
        reveal(VISIBLE_MS);
    }

    void showMessage(String text) {
        pill.set(0, false, text, false);
        reveal(VISIBLE_MS);
    }

    void showWarning(String text) {
        pill.set(0, false, text, true);
        reveal(WARNING_MS);
    }

    void hideNow() {
        main.removeCallbacks(hide);
        pill.animate().cancel();
        pill.setAlpha(0f);
        pill.setVisibility(View.GONE);
    }

    boolean isShowing() {
        return pill.getVisibility() == View.VISIBLE;
    }

    void remove() {
        main.removeCallbacks(hide);
        windows.removeViewImmediate(pill);
    }

    private void reveal(long visibleMs) {
        main.removeCallbacks(hide);
        pill.animate().cancel();
        pill.setVisibility(View.VISIBLE);
        pill.animate().alpha(1f).setDuration(FADE_IN_MS).start();
        main.postDelayed(hide, visibleMs);
    }

    private void fadeOut() {
        pill.animate().alpha(0f).setDuration(FADE_OUT_MS)
                .withEndAction(() -> pill.setVisibility(View.GONE)).start();
    }

    private static final class Pill extends View {
        private final float dp;
        private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint alert = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint alertMark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path speaker = new Path();
        private int volume;
        private boolean muted;
        private String message;
        private boolean warning;

        Pill(Context context) {
            super(context);
            dp = context.getResources().getDisplayMetrics().density;
            background.setColor(0xE6141820);
            track.setColor(0x40FFFFFF);
            fill.setColor(0xFFFFFFFF);
            icon.setColor(0xFFFFFFFF);
            icon.setStrokeWidth(2 * dp);
            icon.setStrokeCap(Paint.Cap.ROUND);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(16 * dp);
            text.setTextAlign(Paint.Align.RIGHT);
            alert.setColor(0xFFFFB020);
            alertMark.setColor(0xFF141820);
            alertMark.setTextSize(15 * dp);
            alertMark.setFakeBoldText(true);
            alertMark.setTextAlign(Paint.Align.CENTER);
        }

        void set(int volume, boolean muted, String message, boolean warning) {
            this.volume = volume;
            this.muted = muted;
            this.message = message;
            this.warning = warning;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), mid = h / 2;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, mid, mid, background);
            float baseline = mid - (text.descent() + text.ascent()) / 2;

            if (message != null) {
                float centre = w / 2;
                if (warning) {
                    float cx = 30 * dp, r = 10 * dp;
                    canvas.drawCircle(cx, mid, r, alert);
                    canvas.drawText("!", cx, mid - (alertMark.descent() + alertMark.ascent()) / 2, alertMark);
                    centre = (cx + r + w) / 2;
                }
                text.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(message, centre, baseline, text);
                text.setTextAlign(Paint.Align.RIGHT);
                return;
            }

            float left = 18 * dp;
            speaker.rewind();
            speaker.moveTo(left, mid - 4 * dp);
            speaker.lineTo(left + 5 * dp, mid - 4 * dp);
            speaker.lineTo(left + 11 * dp, mid - 9 * dp);
            speaker.lineTo(left + 11 * dp, mid + 9 * dp);
            speaker.lineTo(left + 5 * dp, mid + 4 * dp);
            speaker.lineTo(left, mid + 4 * dp);
            speaker.close();
            canvas.drawPath(speaker, icon);
            float x = left + 15 * dp;
            if (muted) {
                canvas.drawLine(x, mid - 5 * dp, x + 10 * dp, mid + 5 * dp, icon);
                canvas.drawLine(x, mid + 5 * dp, x + 10 * dp, mid - 5 * dp, icon);
            }

            float barStart = left + 34 * dp, barEnd = w - 58 * dp, half = 2 * dp;
            rect.set(barStart, mid - half, barEnd, mid + half);
            canvas.drawRoundRect(rect, half, half, track);
            if (!muted && volume > 0) {
                rect.right = barStart + (barEnd - barStart) * Math.min(volume, 100) / 100f;
                canvas.drawRoundRect(rect, half, half, fill);
            }
            canvas.drawText(muted ? "–" : String.valueOf(volume), w - 18 * dp, baseline, text);
        }
    }
}
