package local.seransate;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Branded cold-launch layer over the first frame of the home screen. */
final class StartupMark extends FrameLayout {
    private static final int REVEAL_MS = 880;
    private static final int EXIT_MS = 260;
    private static final int FALLBACK_MS = 1_650;

    private final StartupGlyph glyph;
    private final TextView wordmark;
    private final boolean motion;
    private final Runnable onDismissed;
    private final Path curtain = new Path();
    private boolean revealed;
    private boolean contentReady;
    private boolean dismissing;
    private float exitProgress;
    private ValueAnimator reveal;
    private ValueAnimator exit;
    private final Runnable startReveal = this::revealMark;
    private final Runnable finishWaiting = this::dismiss;

    StartupMark(Context context, boolean motion, Runnable onDismissed) {
        super(context);
        this.motion = motion;
        this.onDismissed = onDismissed;
        revealed = !motion;
        setBackgroundColor(context.getColor(R.color.serans_launch_ground));
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        glyph = new StartupGlyph(context);
        glyph.setProgress(motion ? 0f : 1f);
        glyph.setTranslationY(dp(-18));
        addView(glyph, new LayoutParams(dp(172), dp(172), Gravity.CENTER));

        wordmark = new TextView(context);
        wordmark.setText(R.string.serans_launch_wordmark);
        wordmark.setTextColor(context.getColor(R.color.serans_launch_ivory));
        wordmark.setTextSize(16);
        wordmark.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wordmark.setLetterSpacing(0.19f);
        wordmark.setGravity(Gravity.CENTER);
        wordmark.setTranslationY(dp(55));
        if (motion) wordmark.setAlpha(0f);
        addView(wordmark, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        postDelayed(finishWaiting, FALLBACK_MS);
        if (motion && hasWindowFocus()) postOnAnimation(startReveal);
        if (revealed && contentReady) post(this::dismiss);
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus && motion) postOnAnimation(startReveal);
    }

    private void revealMark() {
        if (reveal != null || dismissing) return;
        reveal = ValueAnimator.ofFloat(0f, 1f);
        reveal.setDuration(REVEAL_MS);
        reveal.setInterpolator(new LinearInterpolator());
        reveal.addUpdateListener(animation -> {
            float progress = (float) animation.getAnimatedValue();
            glyph.setProgress(progress);
            wordmark.setAlpha(Math.max(0f, Math.min(1f, (progress - 0.52f) / 0.27f)));
        });
        reveal.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                revealed = true;
                if (contentReady) dismiss();
            }
        });
        reveal.start();
    }

    void onContentReady() {
        contentReady = true;
        if (revealed) dismiss();
    }

    private void dismiss() {
        if (dismissing || !isAttachedToWindow()) return;
        dismissing = true;
        if (!motion) {
            removeLayer();
            return;
        }
        exit = ValueAnimator.ofFloat(0f, 1f);
        exit.setDuration(EXIT_MS);
        exit.setInterpolator(new PathInterpolator(0.48f, 0.04f, 0.32f, 1f));
        exit.addUpdateListener(animation -> {
            exitProgress = (float) animation.getAnimatedValue();
            invalidate();
        });
        exit.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                removeLayer();
            }
        });
        exit.start();
    }

    @Override
    public void draw(Canvas canvas) {
        if (exitProgress == 0f) {
            super.draw(canvas);
            return;
        }
        float cut = dp(52);
        float edge = (getHeight() + cut) * (1f - exitProgress);
        curtain.rewind();
        curtain.moveTo(0, 0);
        curtain.lineTo(getWidth(), 0);
        curtain.lineTo(getWidth(), Math.max(0, edge - cut));
        curtain.lineTo(0, edge);
        curtain.close();
        int saved = canvas.save();
        canvas.clipPath(curtain);
        super.draw(canvas);
        canvas.restoreToCount(saved);
    }

    private void removeLayer() {
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).removeView(this);
            onDismissed.run();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(startReveal);
        removeCallbacks(finishWaiting);
        if (reveal != null) {
            reveal.removeAllListeners();
            reveal.cancel();
        }
        if (exit != null) {
            exit.removeAllListeners();
            exit.cancel();
        }
        super.onDetachedFromWindow();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
