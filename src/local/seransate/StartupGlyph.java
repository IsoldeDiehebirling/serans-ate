package local.seransate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** The launch emblem uses two offset panes, with the SERANS trace set into the front pane. */
final class StartupGlyph extends View {
    private static final float SIZE = 144f;
    private static final int REAR_FILL = 0xff302822;
    private static final int FRONT_FILL = 0xff211e1b;
    private static final int DIVIDER = 0xff625247;
    private static final int ETCH = 0xff8c7560;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pane = new Path();
    private final Path inset = new Path();
    private final Path trace = new Path();
    private final Path drawnTrace = new Path();
    private final PathMeasure traceLength;
    private final int ivory;
    private final int copper;
    private final int mint;
    private final RadialGradient ambient;
    private final LinearGradient scanLight;
    private float progress = 1f;

    StartupGlyph(Context context) {
        super(context);
        ivory = context.getColor(R.color.serans_launch_ivory);
        copper = context.getColor(R.color.serans_launch_copper);
        mint = context.getColor(R.color.serans_launch_mint);
        pane.moveTo(34, 38);
        pane.lineTo(89, 38);
        pane.lineTo(110, 59);
        pane.lineTo(110, 95);
        pane.quadTo(110, 103, 102, 103);
        pane.lineTo(34, 103);
        pane.quadTo(26, 103, 26, 95);
        pane.lineTo(26, 46);
        pane.quadTo(26, 38, 34, 38);
        pane.close();

        inset.moveTo(38, 57);
        inset.lineTo(91, 57);
        inset.lineTo(101, 67);
        inset.lineTo(101, 94);
        inset.lineTo(35, 94);
        inset.lineTo(35, 60);
        inset.close();

        trace.moveTo(87, 62);
        trace.lineTo(71, 62);
        trace.lineTo(65, 68);
        trace.lineTo(65, 74);
        trace.lineTo(80, 74);
        trace.lineTo(88, 81);
        trace.lineTo(88, 86);
        trace.lineTo(82, 91);
        trace.lineTo(66, 91);
        traceLength = new PathMeasure(trace, false);

        ambient = new RadialGradient(74, 70, 70, new int[]{0x786f523a, 0x31514334, 0x00514334},
                new float[]{0f, 0.66f, 1f}, Shader.TileMode.CLAMP);
        scanLight = new LinearGradient(-18, 0, 4, 0, new int[]{0x00a8d5c4, 0x3ea8d5c4, 0x00a8d5c4},
                new float[]{0f, 0.83f, 1f}, Shader.TileMode.CLAMP);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    void setProgress(float progress) {
        this.progress = progress;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth(), getHeight()) / SIZE;
        canvas.save();
        canvas.translate((getWidth() - SIZE * scale) / 2f, (getHeight() - SIZE * scale) / 2f);
        canvas.scale(scale, scale);
        drawPanes(canvas);
        canvas.restore();
    }

    private void drawPanes(Canvas canvas) {
        float layering = phase(0f, 0.34f);
        float read = phase(0.23f, 0.77f);
        float illuminate = phase(0.69f, 0.93f);

        fill(0xffffffff);
        paint.setShader(ambient);
        canvas.drawCircle(74, 70, 70, paint);
        paint.setShader(null);

        canvas.save();
        canvas.translate(6 + 6 * layering, -5 - 7 * layering);
        fill(REAR_FILL);
        canvas.drawPath(pane, paint);
        stroke(ETCH, 1.45f);
        canvas.drawPath(pane, paint);
        stroke(copper, 1f);
        canvas.drawLine(83, 42, 91, 42, paint);
        canvas.drawLine(99, 49, 105, 55, paint);
        canvas.restore();

        canvas.save();
        canvas.translate(-4 + 4 * layering, 5 - 5 * layering);
        fill(FRONT_FILL);
        canvas.drawPath(pane, paint);
        stroke(withOpacity(ivory, 0.76f + 0.24f * layering), 2.2f);
        canvas.drawPath(pane, paint);
        stroke(DIVIDER, 0.9f);
        canvas.drawPath(inset, paint);
        canvas.drawLine(39, 54, 97, 54, paint);
        stroke(ETCH, 0.9f);
        canvas.drawLine(46, 47, 59, 47, paint);
        fill(copper);
        canvas.drawCircle(36, 47, 1.2f, paint);
        fill(ETCH);
        canvas.drawCircle(40.5f, 47, 1.1f, paint);

        drawReadout(canvas, read, illuminate);
        canvas.restore();
    }

    private void drawReadout(Canvas canvas, float read, float illuminate) {
        fill(0xff6d5946);
        for (int x = 43; x <= 94; x += 10) {
            for (int y = 64; y <= 91; y += 8) {
                canvas.drawCircle(x, y, 0.53f, paint);
            }
        }
        stroke(ETCH, 1.1f);
        canvas.drawLine(42, 70, 53, 70, paint);
        canvas.drawLine(42, 76, 49, 76, paint);
        canvas.drawLine(42, 82, 55, 82, paint);
        if (read > 0f && read < 1f) {
            float scanX = 35 + 71 * read;
            canvas.save();
            canvas.clipPath(inset);
            canvas.translate(scanX, 0);
            fill(0xffffffff);
            paint.setShader(scanLight);
            canvas.drawRect(-18, 57, 4, 94, paint);
            paint.setShader(null);
            stroke(withOpacity(mint, 0.72f), 0.9f);
            canvas.drawLine(0, 57, 0, 94, paint);
            canvas.restore();
        }

        drawnTrace.rewind();
        traceLength.getSegment(0, traceLength.getLength() * read, drawnTrace, true);
        stroke(copper, 1.85f);
        canvas.drawPath(drawnTrace, paint);
        fill(withOpacity(mint, illuminate * 0.23f));
        canvas.drawCircle(66, 91, 4.1f, paint);
        fill(withOpacity(mint, illuminate));
        canvas.drawCircle(66, 91, 2.25f, paint);
    }

    private float phase(float start, float end) {
        float time = Math.max(0f, Math.min(1f, (progress - start) / (end - start)));
        return time * time * (3f - 2f * time);
    }

    private static int withOpacity(int color, float opacity) {
        return (Math.round(255 * opacity) << 24) | (color & 0x00ffffff);
    }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(width);
    }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }
}
