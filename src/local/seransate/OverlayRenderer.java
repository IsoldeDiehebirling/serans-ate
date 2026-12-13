package local.seransate;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;

/** Draws the three overlay forms and defines the card's shared draw and touch geometry. */
final class OverlayRenderer {
    static final int WINDOW_INK = 0xfff2efe4;
    static final int WINDOW_MUTED = 0xffafb5ab;
    static final int CARD_PAD = 14;
    static final int CARD_RADIUS = 20;
    static final int HEAD_H = 42;
    static final int FOOT_H = 30;
    static final int TOUCH_DP = 48;
    static final float TITLE_SP = 13f;
    static final float BODY_SP = 11.5f;
    private static final float CHIP_SP = 11f;
    static final float PILL_SP = 13f;
    private static final int COLOR_SURFACE = 0xEB181412;
    private static final int COLOR_STROKE = 0x17FFFFFF;
    private static final int BALL_DIAMETER = 40;

    private OverlayRenderer() {}

    static void drawBall(Canvas canvas, float width, float height, int status, float toLeft, float toRight) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float inset = width / 2f - BALL_DIAMETER * .1f;
        float centerX = width / 2f - inset * Math.max(0, 1 - toLeft / BALL_DIAMETER)
                + inset * Math.max(0, 1 - toRight / BALL_DIAMETER);
        float centerY = height / 2f;
        float radius = BALL_DIAMETER / 2f;
        paint.setColor(COLOR_SURFACE);
        paint.setShadowLayer(6, 0, 2, 0x66000000);
        canvas.drawCircle(centerX, centerY, radius, paint);
        paint.clearShadowLayer();
        paint.setColor(COLOR_STROKE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        canvas.drawCircle(centerX, centerY, radius - .5f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(status);
        canvas.drawCircle(centerX, centerY, 4.5f, paint);
    }

    static void drawPill(Canvas canvas, float width, float height, int status, String label,
            DisplayMetrics metrics, boolean edgeHighlight, int accent) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        drawSurface(canvas, paint, width, height, CARD_RADIUS, metrics, edgeHighlight, accent);
        paint.setColor(status);
        canvas.drawCircle(14f, height / 2f, 4.5f, paint);
        float size = textDp(PILL_SP, metrics);
        drawCenteredText(canvas, paint, label, 24f, height / 2f, size, WINDOW_INK, true, width - 43f);
        drawCenteredText(canvas, paint, "›", width - 16f, height / 2f, size, WINDOW_MUTED, false, 14f);
    }

    static final class CardLayout {
        final float width;
        final float height;
        final float headerHeight;
        final float footerHeight;
        final RectF closeHit;
        final RectF body;
        final RectF copy;
        final RectF send;
        final RectF askAgain;
        final RectF more;
        final RectF cancel;
        final RectF confirm;
        final DisplayMetrics metrics;

        CardLayout(float width, float height, DisplayMetrics metrics, boolean structure) {
            this.width = width;
            this.height = height;
            this.metrics = metrics;
            headerHeight = Math.max(HEAD_H, textDp(TITLE_SP, metrics) + 10);
            footerHeight = Math.max(FOOT_H, textDp(CHIP_SP, metrics) + 8);
            closeHit = new RectF(Math.max(0, width - TOUCH_DP), 0, width, Math.min(height, TOUCH_DP));
            float horizontalPad = Math.min(CARD_PAD, Math.max(0, (width - 3 * TOUCH_DP) / 2));
            float slotWidth = (width - 2 * horizontalPad) / (structure ? 4 : 3);
            float actionTop = Math.max(0, height - TOUCH_DP);
            copy = new RectF(horizontalPad, actionTop, horizontalPad + slotWidth, height);
            askAgain = new RectF(copy.right, actionTop, copy.right + slotWidth, height);
            send = structure ? new RectF(askAgain.right, actionTop, askAgain.right + slotWidth, height) : null;
            more = new RectF(structure ? send.right : askAgain.right, actionTop, width - horizontalPad, height);
            float bodyTop = Math.min(height, headerHeight);
            float bodyBottom = Math.max(bodyTop, height - footerHeight);
            body = new RectF(horizontalPad, bodyTop, width - horizontalPad, bodyBottom);
            float mid = width / 2f;
            cancel = new RectF(horizontalPad, actionTop, mid - 4, height);
            confirm = new RectF(mid + 4, actionTop, width - horizontalPad, height);
        }
    }

    static final class OverlayText {
        private final StaticLayout layout;
        private final RectF area;
        private final int lastStart;

        OverlayText(String content, CardLayout card) {
            area = new RectF(card.body);
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(textDp(BODY_SP, card.metrics));
            layout = StaticLayout.Builder.obtain(content, 0, content.length(), paint,
                    Math.max(1, (int) area.width()))
                    .setIncludePad(false)
                    .setUseLineSpacingFromFallbacks(true)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                    .setLineSpacing(2f, 1f)
                    .build();
            int lines = layout.getLineCount();
            lastStart = lines > 1 && endLine(lines - 2) == lines ? lines - 2 : Math.max(0, lines - 1);
        }

        int maxScroll() {
            return layout.getLineTop(lastStart);
        }

        CharSequence visibleText(int scroll) {
            int start = firstLine(scroll);
            int end = endLine(start);
            return layout.getText().subSequence(layout.getLineStart(start), layout.getLineStart(end));
        }

        void draw(Canvas canvas, int scroll, int color) {
            int start = firstLine(scroll);
            int end = endLine(start);
            if (end <= start) {
                return;
            }
            int startTop = layout.getLineTop(start);
            TextPaint paint = layout.getPaint();
            paint.setColor(color);
            boolean more = end < layout.getLineCount();
            int completeEnd = more ? end - 1 : end;
            if (completeEnd > start) {
                int saved = canvas.save();
                canvas.clipRect(area.left, area.top, area.right,
                        area.top + layout.getLineTop(completeEnd) - startTop);
                canvas.translate(area.left, area.top - startTop);
                layout.draw(canvas);
                canvas.restoreToCount(saved);
            }
            if (more) {
                drawMoreHint(canvas, paint);
                int last = end - 1;
                String line = layout.getText().subSequence(layout.getLineStart(last),
                        layout.getLineVisibleEnd(last)).toString();
                float available = area.width() - paint.measureText("…");
                CharSequence shortened = TextUtils.ellipsize(line, paint, Math.max(0, available),
                        TextUtils.TruncateAt.END);
                String display = shortened.toString();
                if (!display.endsWith("…")) {
                    display += "…";
                }
                StaticLayout summary = StaticLayout.Builder.obtain(display, 0, display.length(), paint,
                        layout.getWidth()).setIncludePad(false).setMaxLines(1).build();
                int saved = canvas.save();
                canvas.clipRect(area.left, area.top, area.right, area.bottom);
                float baseline = area.top + layout.getLineBaseline(last) - startTop;
                canvas.translate(area.left, baseline - summary.getLineBaseline(0));
                summary.draw(canvas);
                canvas.restoreToCount(saved);
            }
        }


        /** Small down-chevron in the body's bottom-right corner while more text waits below. */
        private void drawMoreHint(Canvas canvas, TextPaint paint) {
            float unit = paint.getTextSize() / BODY_SP;
            int accent = 0xffe8a46b;
            Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
            hint.setStyle(Paint.Style.STROKE);
            hint.setStrokeWidth(Math.max(1f, 1.5f * unit));
            hint.setColor(accent);
            float cx = area.right - 10f * unit;
            float cy = area.bottom - 9f * unit;
            float r = 5f * unit;
            int saved = canvas.save();
            canvas.clipRect(area);
            canvas.drawLine(cx - r, cy - r * 0.4f, cx, cy + r * 0.6f, hint);
            canvas.drawLine(cx, cy + r * 0.6f, cx + r, cy - r * 0.4f, hint);
            canvas.restoreToCount(saved);
        }

        private int firstLine(int scroll) {
            return Math.min(lastStart, layout.getLineForVertical(Math.max(0, scroll)));
        }

        private int endLine(int start) {
            int end = start;
            int top = layout.getLineTop(start);
            int lineCount = layout.getLineCount();
            int lineHeight = Math.max(1, layout.getLineTop(Math.min(start + 1, lineCount)) - top);
            int cap = Math.max(2, (int) Math.ceil(area.height() / (float) lineHeight));
            while (end < lineCount && end - start < cap
                    && layout.getLineTop(end + 1) - top <= area.height()) {
                end++;
            }
            return end;
        }
    }

    static final class CardLabels {
        final String closeQuestion;
        final String cancel;
        final String close;
        final String copy;

        CardLabels(String closeQuestion, String cancel, String close, String copy) {
            this.closeQuestion = closeQuestion;
            this.cancel = cancel;
            this.close = close;
            this.copy = copy;
        }
    }

    static void drawCard(Canvas canvas, boolean confirmingClose, CardLayout card, OverlayText content,
            int scroll, int statusColor, String title, CardLabels labels, String askLabel, String sendLabel, boolean canCopy,
            boolean canAskAgain, int contentAlpha, boolean roundCorners, boolean edgeHighlight, int accent) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        drawSurface(canvas, paint, card.width, card.height, roundCorners ? CARD_RADIUS : 5f,
                card.metrics, edgeHighlight, accent);
        if (confirmingClose) {
            paint.setTextAlign(Paint.Align.CENTER);
            float headingY = Math.min(card.headerHeight / 2f, card.cancel.top / 2f);
            drawCenteredText(canvas, paint, labels.closeQuestion, card.width / 2f, headingY,
                    textDp(TITLE_SP, card.metrics), WINDOW_INK, true, card.width - 2 * CARD_PAD);
            drawActionChip(canvas, card, paint, card.cancel, labels.cancel, true);
            drawActionChip(canvas, card, paint, card.confirm, labels.close, true);
            return;
        }
        drawHeader(canvas, card, paint, statusColor, title);
        if (content != null && contentAlpha > 0) {
            content.draw(canvas, scroll, (WINDOW_MUTED & 0x00ffffff) | (contentAlpha << 24));
        }
        drawActionChip(canvas, card, paint, card.copy, labels.copy, canCopy);
        drawActionChip(canvas, card, paint, card.askAgain, askLabel, canAskAgain);
        if (card.send != null) drawActionChip(canvas, card, paint, card.send, sendLabel, canAskAgain);
        drawActionChip(canvas, card, paint, card.more, "⋯", true);
    }

    private static void drawHeader(Canvas canvas, CardLayout card, Paint paint, int statusColor, String title) {
        float centerY = card.headerHeight / 2f;
        paint.setColor(statusColor);
        canvas.drawCircle(card.body.left + 4.5f, centerY, 4.5f, paint);
        float titleLeft = card.body.left + 16f;
        paint.setTextAlign(Paint.Align.LEFT);
        drawCenteredText(canvas, paint, title, titleLeft, centerY, textDp(TITLE_SP, card.metrics),
                WINDOW_INK, true, card.closeHit.left - titleLeft);
        float centerX = card.closeHit.centerX();
        paint.setColor(0x13ffffff);
        canvas.drawCircle(centerX, centerY, 14f, paint);
        paint.setColor(WINDOW_MUTED);
        paint.setStrokeWidth(1.25f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(centerX - 4, centerY - 4, centerX + 4, centerY + 4, paint);
        canvas.drawLine(centerX + 4, centerY - 4, centerX - 4, centerY + 4, paint);
    }

    private static void drawActionChip(Canvas canvas, CardLayout card, Paint paint, RectF hit, String label,
            boolean enabled) {
        float bottom = card.height - 4f;
        float height = Math.max(26f, card.footerHeight - 4f);
        float top = bottom - height;
        float left = hit.left + 2f;
        float right = hit.right - 2f;
        fill(canvas, paint, left, top, right, bottom, 9f, enabled ? 0x13ffffff : 0x08ffffff);
        paint.setTextAlign(Paint.Align.CENTER);
        drawCenteredText(canvas, paint, label, hit.centerX(), (top + bottom) / 2f,
                textDp(CHIP_SP, card.metrics), enabled ? WINDOW_INK : WINDOW_MUTED, false, right - left - 4f);
    }

    static void drawSurface(Canvas canvas, Paint paint, float width, float height, float radius,
            DisplayMetrics metrics, boolean edgeHighlight, int accent) {
        float density = metrics.density;
        paint.setColor(COLOR_SURFACE);
        // The overlay canvas has already been scaled from physical pixels to dp.
        paint.setShadowLayer(Math.round(12 * density) / density, 0f, Math.round(4 * density) / density, 0x66000000);
        canvas.drawRoundRect(1, 1, width - 1, height - 4, radius, radius, paint);
        paint.clearShadowLayer();
        outline(canvas, paint, 1.5f, 1.5f, width - 1.5f, height - 4.5f, radius, COLOR_STROKE);
        if (edgeHighlight) {
            outline(canvas, paint, 2.5f, 2.5f, width - 2.5f, height - 5.5f, radius - 1,
                    (accent & 0x00FFFFFF) | 0x14000000);
        }
    }

    static float textDp(float size, DisplayMetrics metrics) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics) / metrics.density;
    }

    private static float centeredBaseline(Paint paint, float centerY) {
        return centerY - (paint.ascent() + paint.descent()) / 2;
    }

    static void drawCenteredText(Canvas canvas, Paint paint, String text, float x, float centerY,
            float size, int color, boolean bold, float maxWidth) {
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(size);
        paint.setColor(color);
        if (paint.measureText(text) > maxWidth) {
            text = TextUtils.ellipsize(text, new TextPaint(paint), Math.max(0, maxWidth), TextUtils.TruncateAt.END).toString();
        }
        canvas.drawText(text, x, centeredBaseline(paint, centerY), paint);
    }

    static void fill(Canvas canvas, Paint paint, float left, float top, float right, float bottom, float radius, int color) {
        paint.setColor(color);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
    }

    static void outline(Canvas canvas, Paint paint, float left, float top, float right, float bottom, float radius, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        fill(canvas, paint, left, top, right, bottom, radius, color);
        paint.setStyle(Paint.Style.FILL);
    }
}
