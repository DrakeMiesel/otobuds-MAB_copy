package com.example.dpoae;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/**
 * The averaged spectrum a measurement scored for one test frequency, zoomed
 * from just below 2f1-f2 to just above 2f2-f1: the stimulus tones f1/f2
 * (red), the response 2f1-f2 (green, with its SNR), 2f2-f1 (purple), the
 * noise bands the SNR is measured against (shaded) and their mean level.
 * Levels are the app's units, 10*log10 of FFT power (Signal.calcSNR).
 */
public class DetailSpectrumView extends View {
    private static final int TONE = Color.rgb(198, 40, 40), DP = Color.rgb(46, 125, 50),
            DP2 = Color.rgb(123, 31, 162), TRACE = Color.rgb(21, 101, 192);

    private double[] spec;              // power per 1 Hz bin
    private int f1, f2, dp, dp2;
    private double snr, noiseDb;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dpx;

    public DetailSpectrumView(Context c) {
        this(c, null);
    }

    public DetailSpectrumView(Context c, AttributeSet a) {
        super(c, a);
        dpx = c.getResources().getDisplayMetrics().density;
    }

    void setData(double[] spec, int f1, int f2, int dp, int dp2, double snr, double noiseDb) {
        this.spec = spec;
        this.f1 = f1; this.f2 = f2; this.dp = dp; this.dp2 = dp2;
        this.snr = snr; this.noiseDb = noiseDb;
        invalidate();
    }

    private static double db(double p) {
        return 10 * Math.log10(Math.max(p, 1e-12));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        paint.setTextSize(11 * dpx);
        if (spec == null) {
            paint.setColor(Color.rgb(120, 120, 120));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Run a test to see its spectrum here", w / 2, h / 2, paint);
            return;
        }
        int lo = Math.max(1, Math.min(dp, f1) - 200), hi = Math.min(spec.length - 1, Math.max(dp2, f2) + 200);
        double top = -1e9;
        for (int b = lo; b <= hi; b++) top = Math.max(top, db(spec[b]));
        top += 8;
        double bottom = noiseDb - 25;
        float left = 36 * dpx, right = w - 6 * dpx, plotTop = 58 * dpx, plotBottom = h - 20 * dpx;

        // grid + axes
        paint.setTextAlign(Paint.Align.RIGHT);
        for (int v = (int) (Math.ceil(bottom / 20) * 20); v <= top; v += 20) {
            float y = y(v, bottom, top, plotTop, plotBottom);
            paint.setColor(Color.rgb(228, 232, 238));
            paint.setStrokeWidth(1);
            canvas.drawLine(left, y, right, y, paint);
            paint.setColor(Color.rgb(95, 107, 122));
            canvas.drawText(String.valueOf(v), left - 4 * dpx, y + 4 * dpx, paint);
        }
        paint.setTextAlign(Paint.Align.CENTER);
        int step = (hi - lo) > 1200 ? 500 : 250;
        for (int f = (lo / step + 1) * step; f < hi; f += step) {
            float x = x(f, lo, hi, left, right);
            canvas.drawText(String.format(Locale.US, "%.2f kHz", f / 1000f), x, h - 4 * dpx, paint);
        }

        // noise bands around 2f1-f2 (bins 3..200 Hz either side) and their mean
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(40, 46, 125, 50));
        canvas.drawRect(x(dp - 202, lo, hi, left, right), plotTop, x(dp - 2, lo, hi, left, right), plotBottom, paint);
        canvas.drawRect(x(dp + 2, lo, hi, left, right), plotTop, x(dp + 202, lo, hi, left, right), plotBottom, paint);
        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(1.5f * dpx);
        dash.setColor(DP);
        dash.setPathEffect(new DashPathEffect(new float[]{6 * dpx, 4 * dpx}, 0));
        float yNoise = y(noiseDb, bottom, top, plotTop, plotBottom);
        canvas.drawLine(x(dp - 202, lo, hi, left, right), yNoise, x(dp + 202, lo, hi, left, right), yNoise, dash);

        // spectrum (peak-hold per pixel so narrow tones stay visible)
        Paint trace = new Paint(Paint.ANTI_ALIAS_FLAG);
        trace.setStyle(Paint.Style.STROKE);
        trace.setStrokeWidth(1.3f * dpx);
        trace.setColor(TRACE);
        Path path = new Path();
        int cols = (int) (right - left);
        for (int c = 0; c < cols; c++) {
            int b0 = lo + (int) ((long) c * (hi - lo) / cols), b1 = Math.max(b0 + 1, lo + (int) ((long) (c + 1) * (hi - lo) / cols));
            double v = -1e9;
            for (int b = b0; b < b1 && b <= hi; b++) v = Math.max(v, db(spec[b]));
            float y = y(v, bottom, top, plotTop, plotBottom);
            if (c == 0) path.moveTo(left + c, y); else path.lineTo(left + c, y);
        }
        canvas.drawPath(path, trace);

        // markers + labels in staggered rows above the plot
        marker(canvas, f1, "f1 " + f1 + " Hz", TONE, 0, lo, hi, left, right, plotTop, plotBottom, bottom, top);
        marker(canvas, f2, "f2 " + f2 + " Hz", TONE, 1, lo, hi, left, right, plotTop, plotBottom, bottom, top);
        marker(canvas, dp, String.format(Locale.US, "2f1-f2 %d Hz · SNR %.1f dB", dp, snr), DP, 2, lo, hi,
                left, right, plotTop, plotBottom, bottom, top);
        if (dp2 < spec.length) {
            marker(canvas, dp2, "2f2-f1", DP2, 1, lo, hi, left, right, plotTop, plotBottom, bottom, top);
        }
    }

    private void marker(Canvas c, int f, String label, int color, int row, int lo, int hi, float left, float right,
                        float plotTop, float plotBottom, double bottom, double top) {
        float x = x(f, lo, hi, left, right);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStrokeWidth(1.4f * dpx);
        p.setPathEffect(new DashPathEffect(new float[]{5 * dpx, 4 * dpx}, 0));
        c.drawLine(x, plotTop, x, plotBottom, p);
        p.setPathEffect(null);
        float yv = y(db(spec[f]), bottom, top, plotTop, plotBottom);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dpx);
        c.drawCircle(x, yv, 4 * dpx, p);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(12 * dpx);
        p.setFakeBoldText(row == 2);
        float tw = p.measureText(label);
        float tx = Math.max(left, Math.min(x - tw / 2, right - tw));
        float ty = (row == 2 ? 14 : row == 0 ? 30 : 46) * dpx;
        c.drawText(label, tx, ty, p);
    }

    private static float x(double f, int lo, int hi, float left, float right) {
        return (float) (left + (f - lo) / (double) (hi - lo) * (right - left));
    }

    private static float y(double v, double bottom, double top, float plotTop, float plotBottom) {
        v = Math.max(bottom, Math.min(top, v));
        return (float) (plotBottom - (v - bottom) / (top - bottom) * (plotBottom - plotTop));
    }
}
