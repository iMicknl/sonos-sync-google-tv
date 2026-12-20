package io.github.imicknl.sonossync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.List;

/**
 * Sound settings panel, opened with the remote's audio key, and the speaker list (first run, or a long press).
 * A focusable accessibility overlay, so it receives the D-pad while open; the window is added on show and
 * removed on hide, so it can never hold focus while invisible. Main thread only.
 */
final class SoundPanel {
    interface Listener {
        void onChange(SoundSettings.Row row, SoundSettings now);

        /** -1/+1 = volume step, 0 = toggle mute. */
        void onVolume(int direction);

        /** The speaker list opened; answer with {@link #showPlayers}. */
        void onOpenPicker();

        void onPick(SonosLocator.Player player);
    }

    private static final long AUTO_CLOSE_MS = 8000;
    // Searching takes 1.5 s and picking needs a moment to read; don't close under the user's hands.
    private static final long PICKER_AUTO_CLOSE_MS = 20_000;
    private static final int PICKER_ROWS = 7;

    private final WindowManager windows;
    private final Listener listener;
    private final Panel view;
    private final WindowManager.LayoutParams params;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable autoClose = this::hide;
    private SoundSettings settings;
    private String title = "Sonos";
    private boolean added;

    // Picker state. players is null while searching.
    private boolean picking;
    private List<SonosLocator.Player> players;
    private int pickIndex;
    private String currentUdn;

    SoundPanel(Context context, Listener listener) {
        windows = context.getSystemService(WindowManager.class);
        this.listener = listener;
        view = new Panel(context);
        float dp = context.getResources().getDisplayMetrics().density;
        params = new WindowManager.LayoutParams(
                Math.round(360 * dp), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = Math.round(32 * dp);
        // Same corner as the volume pill; while the panel is open the volume shows in its header instead.
        params.y = Math.round(28 * dp);
        params.setTitle("SonosSoundPanel");
    }

    void show(SoundSettings settings, String title) {
        this.settings = settings;
        this.title = title;
        picking = false;
        attach();
    }

    /** Opens the speaker list in its searching state; {@code currentUdn} is marked once the list arrives. */
    void showPicker(String currentUdn) {
        this.currentUdn = currentUdn;
        picking = true;
        players = null;
        pickIndex = 0;
        attach();
        listener.onOpenPicker();
    }

    void showPlayers(List<SonosLocator.Player> found) {
        if (!picking || !added) return;
        players = found;
        pickIndex = 0;
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i).udn != null && found.get(i).udn.equals(currentUdn)) pickIndex = i;
        }
        view.requestLayout();
        view.invalidate();
        touch();
    }

    private void attach() {
        if (!added) {
            windows.addView(view, params);
            added = true;
        }
        view.requestFocus();
        view.requestLayout();
        view.invalidate();
        touch();
    }

    void hide() {
        main.removeCallbacks(autoClose);
        if (!added) return;
        windows.removeViewImmediate(view);
        added = false;
        picking = false;
    }

    boolean isShowing() {
        return added;
    }

    boolean isPicking() {
        return added && picking;
    }

    void showVolume(int volume, boolean muted) {
        if (settings == null) return;
        settings.volume = volume;
        settings.muted = muted;
        view.invalidate();
        touch();
    }

    private void touch() {
        main.removeCallbacks(autoClose);
        main.postDelayed(autoClose, picking ? PICKER_AUTO_CLOSE_MS : AUTO_CLOSE_MS);
    }

    private boolean onKey(KeyEvent event) {
        int code = event.getKeyCode();
        // The audio key also reaches the log watcher, which opens and closes the panel; handling it here too
        // would close and reopen it in one press.
        if (code == XiaomiTv.KEYCODE_AUDIO) return true;
        boolean nav = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_BACK;
        if (!nav) {
            // Any other key (an app shortcut, play/pause) means the user moved on.
            hide();
            return false;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        touch();
        if (picking) {
            onPickerKey(code);
            return true;
        }
        SoundSettings.Row changed = null;
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                hide();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                settings.move(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                settings.move(1);
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                changed = settings.press(-1);
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                changed = settings.press(1);
                break;
            default:
                changed = settings.press(0);
                break;
        }
        view.invalidate();
        if (changed == SoundSettings.Row.VOLUME) {
            listener.onVolume(code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0);
        } else if (changed != null) {
            listener.onChange(changed, settings);
        }
        return true;
    }

    private void onPickerKey(int code) {
        int count = players == null ? 0 : players.size();
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                pickIndex = Math.max(0, pickIndex - 1);
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                pickIndex = Math.max(0, Math.min(count - 1, pickIndex + 1));
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (count > 0) listener.onPick(players.get(pickIndex));
                break;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_DPAD_LEFT:
                hide();
                return;
            default:
                break;
        }
        view.invalidate();
    }

    private final class Panel extends View {
        private final float dp;
        private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint focus = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint divider = new Paint();
        private final Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chosen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float pad, header, row, gap;

        Panel(Context context) {
            super(context);
            dp = context.getResources().getDisplayMetrics().density;
            pad = 10 * dp;
            header = 40 * dp;
            row = 44 * dp;
            gap = 13 * dp;
            setFocusable(true);
            setFocusableInTouchMode(true);
            // Nearly opaque: at 90% the launcher's buttons and tiles showed through the rows.
            background.setColor(0xF5141820);
            focus.setColor(0x26FFFFFF);
            divider.setColor(0x26FFFFFF);
            title.setColor(0x99FFFFFF);
            title.setTextSize(13 * dp);
            label.setColor(0xFFFFFFFF);
            label.setTextSize(16 * dp);
            value.setColor(0xFFFFFFFF);
            value.setTextSize(15 * dp);
            value.setTextAlign(Paint.Align.RIGHT);
            dim.setColor(0x99FFFFFF);
            dim.setTextSize(15 * dp);
            dim.setTextAlign(Paint.Align.RIGHT);
            chosen.set(dim);
            chosen.setColor(0xFF34C759);
            on.setColor(0xFF34C759);
            off.setColor(0x40FFFFFF);
            knob.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            float h = header + pad;
            if (picking) {
                h += Math.max(1, Math.min(PICKER_ROWS, players == null ? 0 : players.size())) * row;
            } else if (settings != null) {
                int previous = -1;
                for (SoundSettings.Row r : settings.rows()) {
                    if (previous >= 0 && r.group != previous) h += gap;
                    previous = r.group;
                    h += row;
                }
            }
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(h));
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return onKey(event) || super.dispatchKeyEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!picking && settings == null) return;
            float w = getWidth();
            rect.set(0, 0, w, getHeight());
            canvas.drawRoundRect(rect, 20 * dp, 20 * dp, background);
            if (picking) {
                drawPicker(canvas, w);
                return;
            }
            canvas.drawText(SoundPanel.this.title, 20 * dp, 26 * dp, this.title);

            float top = header;
            int previous = -1;
            for (SoundSettings.Row r : settings.rows()) {
                if (previous >= 0 && r.group != previous) {
                    canvas.drawRect(20 * dp, top + gap / 2, w - 20 * dp, top + gap / 2 + dp, divider);
                    top += gap;
                }
                previous = r.group;
                float mid = top + row / 2;
                if (r == settings.focus) drawFocus(canvas, w, top);
                canvas.drawText(r.label, 20 * dp, baseline(label, mid), label);
                switch (r) {
                    case VOLUME: drawVolume(canvas, w, mid); break;
                    case NIGHT: drawSwitch(canvas, w, mid, settings.night); break;
                    case SPEECH: drawSwitch(canvas, w, mid, settings.speech); break;
                    case LOUDNESS: drawSwitch(canvas, w, mid, settings.loudness); break;
                    case BASS: drawTone(canvas, w, mid, settings.bass); break;
                    case TREBLE: drawTone(canvas, w, mid, settings.treble); break;
                }
                top += row;
            }
        }

        private void drawPicker(Canvas canvas, float w) {
            canvas.drawText("Choose speaker", 20 * dp, 26 * dp, title);
            float top = header;
            if (players == null || players.isEmpty()) {
                String text = players == null ? "Searching…" : "No Sonos speakers found";
                canvas.drawText(text, 20 * dp, baseline(label, top + row / 2), label);
                return;
            }
            // Scrolls so the focused row stays visible.
            int first = Math.max(0, Math.min(pickIndex - PICKER_ROWS + 1, players.size() - PICKER_ROWS));
            int last = Math.min(players.size(), first + PICKER_ROWS);
            for (int i = first; i < last; i++) {
                SonosLocator.Player p = players.get(i);
                float mid = top + row / 2;
                if (i == pickIndex) drawFocus(canvas, w, top);
                boolean current = p.udn != null && p.udn.equals(currentUdn);
                String model = (current ? "✓  " : "") + (p.name == null ? "" : p.name);
                Paint modelPaint = current ? chosen : dim;
                canvas.drawText(model, w - 20 * dp, baseline(dim, mid), modelPaint);
                // The room gets what the model name leaves, so a long room name can't run into it.
                float roomWidth = w - 40 * dp - modelPaint.measureText(model) - 12 * dp;
                String room = fit(p.room == null ? p.host : p.room, label, roomWidth);
                canvas.drawText(room, 20 * dp, baseline(label, mid), label);
                top += row;
            }
        }

        private String fit(String text, Paint paint, float width) {
            if (paint.measureText(text) <= width) return text;
            int n = paint.breakText(text, true, Math.max(0, width - paint.measureText("…")), null);
            return text.substring(0, n) + "…";
        }

        private float baseline(Paint paint, float mid) {
            return mid - (paint.descent() + paint.ascent()) / 2;
        }

        private void drawFocus(Canvas canvas, float w, float top) {
            rect.set(pad, top + 2 * dp, w - pad, top + row - 2 * dp);
            canvas.drawRoundRect(rect, 12 * dp, 12 * dp, focus);
        }

        private void drawVolume(Canvas canvas, float w, float mid) {
            float numberRight = w - 20 * dp;
            float end = numberRight - 50 * dp, start = end - 150 * dp, half = 2 * dp;
            rect.set(start, mid - half, end, mid + half);
            canvas.drawRoundRect(rect, half, half, off);
            int level = Math.max(0, settings.volume);
            if (!settings.muted && level > 0) {
                rect.right = start + (end - start) * Math.min(level, 100) / 100f;
                canvas.drawRoundRect(rect, half, half, knob);
            }
            String text = settings.volume < 0 ? "…" : settings.muted ? "Muted" : String.valueOf(settings.volume);
            canvas.drawText(text, numberRight, baseline(value, mid), value);
        }

        private void drawSwitch(Canvas canvas, float w, float mid, boolean state) {
            float right = w - 20 * dp, left = right - 40 * dp, r = 11 * dp;
            rect.set(left, mid - r, right, mid + r);
            canvas.drawRoundRect(rect, r, r, state ? on : off);
            canvas.drawCircle(state ? right - r : left + r, mid, r - 2.5f * dp, knob);
        }

        private void drawTone(Canvas canvas, float w, float mid, int level) {
            float numberRight = w - 20 * dp;
            float end = numberRight - 36 * dp, start = end - 110 * dp, centre = (start + end) / 2;
            float half = 2 * dp;
            rect.set(start, mid - half, end, mid + half);
            canvas.drawRoundRect(rect, half, half, off);
            float x = centre + (end - start) / 2 * level / (float) SoundSettings.TONE_MAX;
            rect.set(Math.min(centre, x), mid - half, Math.max(centre, x), mid + half);
            canvas.drawRect(rect, knob);
            canvas.drawCircle(x, mid, 6 * dp, knob);
            String text = level > 0 ? "+" + level : String.valueOf(level);
            canvas.drawText(text, numberRight, baseline(value, mid), value);
        }
    }
}
