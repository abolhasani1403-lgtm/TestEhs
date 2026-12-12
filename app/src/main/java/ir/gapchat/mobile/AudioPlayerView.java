package ir.gapchat.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.util.Locale;

/**
 * Graphical audio player card for TTS replies: circular play/pause button,
 * animated waveform + seekbar, live duration timer, and save button.
 */
final class AudioPlayerView extends LinearLayout {
    private static final int TEAL = 0xff245944;
    private static final int MINT_BG = 0xffeef6f1;
    private static final int BORDER = 0xffd2e3d9;
    private static final int MUTED = 0xff5a6d65;
    private static final int BAR_INACTIVE = 0xffc7d8cf;

    private static AudioPlayerView activePlayer;

    private final File file;
    private final PlayIconView playBtn;
    private final WaveformView waveform;
    private final SeekBar seekBar;
    private final TextView timeLabel;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private boolean playing;
    private int durationMs;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (player != null && playing) {
                try {
                    int pos = player.getCurrentPosition();
                    int dur = Math.max(durationMs, player.getDuration());
                    durationMs = dur;
                    if (dur > 0) {
                        float ratio = Math.min(1f, Math.max(0f, pos / (float) dur));
                        seekBar.setProgress(Math.round(ratio * 1000));
                        waveform.setProgress(ratio);
                        timeLabel.setText(formatTime(pos) + " / " + formatTime(dur));
                    }
                } catch (Exception ignored) { }
                handler.postDelayed(this, 80);
            }
        }
    };

    AudioPlayerView(Context context, File file, Typeface font, Runnable onSave) {
        super(context);
        this.file = file;
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(MINT_BG);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), BORDER);
        setBackground(bg);
        setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        addView(topRow, new LayoutParams(-1, -2));

        playBtn = new PlayIconView(context);
        playBtn.setContentDescription("پخش یا توقف صدا");
        playBtn.setOnClickListener(v -> toggle());
        topRow.addView(playBtn, new LayoutParams(dp(42), dp(42)));

        LinearLayout center = new LinearLayout(context);
        center.setOrientation(VERTICAL);
        LayoutParams centerParams = new LayoutParams(0, -2, 1);
        centerParams.setMargins(dp(10), 0, dp(10), 0);
        topRow.addView(center, centerParams);

        waveform = new WaveformView(context);
        center.addView(waveform, new LayoutParams(-1, dp(24)));

        seekBar = new SeekBar(context);
        seekBar.setMax(1000);
        seekBar.setPadding(dp(4), dp(2), dp(4), 0);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && player != null && durationMs > 0) {
                    int target = Math.round(durationMs * (progress / 1000f));
                    player.seekTo(target);
                    waveform.setProgress(progress / 1000f);
                    timeLabel.setText(formatTime(target) + " / " + formatTime(durationMs));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        center.addView(seekBar, new LayoutParams(-1, -2));

        TextView saveBtn = new TextView(context);
        saveBtn.setText("ذخیره");
        saveBtn.setTypeface(font);
        saveBtn.setTextSize(11.5f);
        saveBtn.setTextColor(TEAL);
        saveBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable saveBg = new GradientDrawable();
        saveBg.setColor(0xffffffff);
        saveBg.setCornerRadius(dp(10));
        saveBg.setStroke(dp(1), BORDER);
        saveBtn.setBackground(saveBg);
        saveBtn.setOnClickListener(v -> { if (onSave != null) onSave.run(); });
        topRow.addView(saveBtn, new LayoutParams(-2, -2));

        timeLabel = new TextView(context);
        timeLabel.setTypeface(font);
        timeLabel.setTextSize(11);
        timeLabel.setTextColor(MUTED);
        timeLabel.setGravity(Gravity.END);
        timeLabel.setPadding(dp(52), dp(2), dp(4), 0);
        timeLabel.setText("00:00 / " + probeDuration(file));
        addView(timeLabel, new LayoutParams(-1, -2));
    }

    private String probeDuration(File f) {
        MediaPlayer probe = null;
        try {
            probe = new MediaPlayer();
            probe.setDataSource(f.getAbsolutePath());
            probe.prepare();
            durationMs = Math.max(0, probe.getDuration());
            return formatTime(durationMs);
        } catch (Exception e) {
            return "00:00";
        } finally {
            if (probe != null) try { probe.release(); } catch (Exception ignored) { }
        }
    }

    private void toggle() {
        if (playing) {
            pause();
        } else {
            play();
        }
    }

    private void play() {
        if (activePlayer != null && activePlayer != this) activePlayer.stop();
        activePlayer = this;
        try {
            if (player == null) {
                player = new MediaPlayer();
                player.setDataSource(file.getAbsolutePath());
                player.prepare();
                durationMs = Math.max(durationMs, player.getDuration());
                player.setOnCompletionListener(mp -> {
                    playing = false;
                    playBtn.setPlaying(false);
                    handler.removeCallbacks(ticker);
                    seekBar.setProgress(0);
                    waveform.setProgress(0f);
                    timeLabel.setText("00:00 / " + formatTime(durationMs));
                });
            }
            player.start();
            playing = true;
            playBtn.setPlaying(true);
            handler.post(ticker);
        } catch (Exception e) {
            stop();
        }
    }

    private void pause() {
        if (player != null && playing) {
            try { player.pause(); } catch (Exception ignored) { }
        }
        playing = false;
        playBtn.setPlaying(false);
        handler.removeCallbacks(ticker);
    }

    void stop() {
        handler.removeCallbacks(ticker);
        playing = false;
        playBtn.setPlaying(false);
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        if (activePlayer == this) activePlayer = null;
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stop();
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private static String formatTime(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60);
    }

    private static final class PlayIconView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path triangle = new Path();
        private final RectF bar = new RectF();
        private boolean isPlaying;

        PlayIconView(Context c) {
            super(c);
            bg.setColor(TEAL);
            fg.setColor(0xffffffff);
        }

        void setPlaying(boolean value) {
            isPlaying = value;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f;
            canvas.drawCircle(w / 2f, h / 2f, r, bg);
            if (isPlaying) {
                float bw = w * 0.11f, bh = h * 0.38f, gap = w * 0.08f;
                float top = (h - bh) / 2f;
                bar.set(w / 2f - gap / 2f - bw, top, w / 2f - gap / 2f, top + bh);
                canvas.drawRoundRect(bar, 3, 3, fg);
                bar.set(w / 2f + gap / 2f, top, w / 2f + gap / 2f + bw, top + bh);
                canvas.drawRoundRect(bar, 3, 3, fg);
            } else {
                triangle.reset();
                float s = w * 0.18f;
                triangle.moveTo(w / 2f - s * 0.6f, h / 2f - s);
                triangle.lineTo(w / 2f + s * 1.1f, h / 2f);
                triangle.lineTo(w / 2f - s * 0.6f, h / 2f + s);
                triangle.close();
                canvas.drawPath(triangle, fg);
            }
        }
    }

    private static final class WaveformView extends View {
        private static final float[] PATTERN = {
            0.35f, 0.65f, 0.50f, 0.90f, 0.70f, 0.40f, 0.85f, 0.95f,
            0.55f, 0.75f, 0.45f, 0.88f, 0.60f, 0.92f, 0.48f, 0.72f,
            0.80f, 0.42f, 0.90f, 0.66f, 0.52f, 0.78f, 0.44f, 0.62f
        };
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float progress;

        WaveformView(Context c) { super(c); }

        void setProgress(float p) {
            progress = p;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            int n = PATTERN.length;
            float slot = w / n;
            float bw = Math.max(3f, slot * 0.52f);
            for (int i = 0; i < n; i++) {
                float ratio = (i + 0.5f) / n;
                paint.setColor(ratio <= progress ? TEAL : BAR_INACTIVE);
                float bh = Math.max(4f, h * PATTERN[i]);
                float left = i * slot + (slot - bw) / 2f;
                float top = (h - bh) / 2f;
                rect.set(left, top, left + bw, top + bh);
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, paint);
            }
        }
    }
}
