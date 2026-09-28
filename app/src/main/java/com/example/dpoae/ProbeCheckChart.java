package com.example.dpoae;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Probe check plot: for each test frequency, the SNR of 2f1-f2 (green) and
 * 2f2-f1 (purple) as bars (mean over runs, +/-SD error bars), against the
 * 6 dB detection line. With the probe in a coupler or open air there is no
 * ear, so anything reaching the shaded region is distortion from the probe.
 */
public class ProbeCheckChart extends View {
    private static final float Y_MIN = -20, Y_MAX = 30;
    private static final int DP1 = Color.rgb(44, 160, 44), DP2 = Color.rgb(148, 103, 189);

    private List<ProbeReport.Row> rows = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    public ProbeCheckChart(Context c) {
        this(c, null);
    }

    public ProbeCheckChart(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
    }

    void setRows(List<ProbeReport.Row> rows) {
        this.rows = rows == null ? new ArrayList<>() : rows;
        invalidate();
    }

    private float y(float v, float top, float bottom) {
        v = Math.max(Y_MIN, Math.min(Y_MAX, v));
        return bottom - (v - Y_MIN) / (Y_MAX - Y_MIN) * (bottom - top);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float left = 34 * dp, right = w - 6 * dp, top = 22 * dp, bottom = h - 22 * dp;

        // detection region and grid
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(28, 220, 40, 40));
        canvas.drawRect(left, top, right, y((float) ProbeAnalysis.DETECT_SNR_DB, top, bottom), paint);
        paint.setTextSize(11 * dp);
        paint.setTextAlign(Paint.Align.RIGHT);
        for (int v = (int) Y_MIN; v <= Y_MAX; v += 10) {
            float yy = y(v, top, bottom);
            paint.setColor(Color.rgb(225, 225, 225));
            paint.setStrokeWidth(1);
            canvas.drawLine(left, yy, right, yy, paint);
            paint.setColor(Color.rgb(90, 90, 90));
            canvas.drawText(String.valueOf(v), left - 4 * dp, yy + 4 * dp, paint);
        }
        paint.setColor(Color.rgb(90, 90, 90));
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("SNR (dB)", left, top - 8 * dp, paint);

        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setColor(Color.rgb(200, 40, 40));
        dash.setStrokeWidth(2 * dp);
        dash.setStyle(Paint.Style.STROKE);
        dash.setPathEffect(new DashPathEffect(new float[]{8 * dp, 5 * dp}, 0));
        float yDet = y((float) ProbeAnalysis.DETECT_SNR_DB, top, bottom);
        canvas.drawLine(left, yDet, right, yDet, dash);
        paint.setColor(Color.rgb(200, 40, 40));
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("detected (6 dB)", right, yDet - 4 * dp, paint);

        // legend
        paint.setTextAlign(Paint.Align.LEFT);
        float lx = left + 70 * dp;
        paint.setColor(DP1);
        canvas.drawRect(lx, top - 17 * dp, lx + 10 * dp, top - 7 * dp, paint);
        paint.setColor(Color.rgb(60, 60, 60));
        canvas.drawText("2f1-f2", lx + 13 * dp, top - 8 * dp, paint);
        lx += 62 * dp;
        paint.setColor(DP2);
        canvas.drawRect(lx, top - 17 * dp, lx + 10 * dp, top - 7 * dp, paint);
        paint.setColor(Color.rgb(60, 60, 60));
        canvas.drawText("2f2-f1", lx + 13 * dp, top - 8 * dp, paint);

        if (rows.isEmpty()) return;
        float group = (right - left) / rows.size();
        float bar = Math.min(group * 0.28f, 26 * dp);
        float zero = y(0, top, bottom);
        paint.setStrokeWidth(1.5f * dp);
        for (int i = 0; i < rows.size(); i++) {
            ProbeReport.Row r = rows.get(i);
            float cx = left + group * (i + 0.5f);
            drawBar(canvas, cx - bar * 0.55f, bar, (float) r.dp1Snr, (float) r.dp1Sd, DP1, zero, top, bottom);
            drawBar(canvas, cx + bar * 0.55f, bar, (float) r.dp2Snr, (float) r.dp2Sd, DP2, zero, top, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(60, 60, 60));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(String.format(Locale.US, "%.1f kHz", r.f2 / 1000f), cx, h - 6 * dp, paint);
        }
    }

    private void drawBar(Canvas c, float cx, float width, float v, float sd, int color, float zero,
                         float top, float bottom) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        float yv = y(v, top, bottom);
        c.drawRect(cx - width / 2, Math.min(yv, zero), cx + width / 2, Math.max(yv, zero), paint);
        if (sd > 0) {
            paint.setColor(Color.rgb(50, 50, 50));
            float y1 = y(v - sd, top, bottom), y2 = y(v + sd, top, bottom);
            c.drawLine(cx, y1, cx, y2, paint);
            c.drawLine(cx - width / 4, y1, cx + width / 4, y1, paint);
            c.drawLine(cx - width / 4, y2, cx + width / 4, y2, paint);
        }
    }
}
