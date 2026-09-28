package com.example.dpoae;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.provider.MediaStore;
import android.util.AttributeSet;
import android.view.PixelCopy;
import android.view.View;
import android.widget.Toast;

import com.github.mikephil.charting.charts.BarChart;

public class ExtendedBarChart extends BarChart {
    boolean done=false;
    // +/- error per bar (dB), drawn as a vertical line with caps
    private double[] errorBars;
    private final android.graphics.Paint errorPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint labelPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    // Frequencies measured so far (Constants.done); others get no label or error bar.
    private boolean[] measured;

    void setMeasured(boolean[] done) {
        this.measured = done == null ? null : done.clone();
    }

    void setErrorBars(double[] errors) {
        this.errorBars = errors == null ? null : errors.clone();
        errorPaint.setColor(android.graphics.Color.rgb(60, 60, 60));
        errorPaint.setStrokeWidth(3f);
        labelPaint.setColor(android.graphics.Color.BLACK);
        labelPaint.setTextSize(com.github.mikephil.charting.utils.Utils.convertDpToPixel(15f));
        labelPaint.setTextAlign(android.graphics.Paint.Align.CENTER);
        invalidate();
    }
    View vv;
    Activity context;
    public ExtendedBarChart(Context context) {
        super(context);
    }

    public ExtendedBarChart(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ExtendedBarChart(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        drawErrorBars(canvas);

        if (done) {
//            Bitmap bb = Bitmap.createBitmap(vv.getWidth(), vv.getHeight(), Bitmap.Config.ARGB_8888);
//            PixelCopy.request(context.getWindow(), new Rect(0, 0, vv.getWidth(), vv.getHeight()), bb, new PixelCopy.OnPixelCopyFinishedListener() {
//                @Override
//                public void onPixelCopyFinished(int i) {
//                    return;
//                }
//            }, new Handler());
//
//            MediaStore.Images.Media.insertImage(
//                    context.getContentResolver(), bb, Constants.filename, "");  // Saves the image.
//
//            Toast.makeText(context, "Screenshot captured", Toast.LENGTH_LONG).show();

//            View v = context.getWindow().getDecorView().getRootView();
    //            vv.setDrawingCacheEnabled(true);
    //            vv.buildDrawingCache(true);

        }
    }

    private void drawErrorBars(Canvas canvas) {
        if (errorBars == null || getData() == null || getData().getDataSetCount() == 0) return;
        com.github.mikephil.charting.interfaces.datasets.IBarDataSet set = getData().getDataSetByIndex(0);
        float yMin = getAxisLeft().getAxisMinimum(), yMax = getAxisLeft().getAxisMaximum();
        com.github.mikephil.charting.utils.Transformer t = getTransformer(com.github.mikephil.charting.components.YAxis.AxisDependency.LEFT);
        for (int i = 0; i < set.getEntryCount() && i < errorBars.length; i++) {
            com.github.mikephil.charting.data.BarEntry e = set.getEntryForIndex(i);
            if (measured != null && (i >= measured.length || !measured[i])) continue;
            double err = Math.max(0, errorBars[i]);
            float lo = (float) Math.max(yMin, e.getY() - err), hi = (float) Math.min(yMax, e.getY() + err);
            float top = (float) Math.max(e.getY(), 0) > hi ? Math.max(e.getY(), 0) : hi;
            float[] pts = {e.getX(), lo, e.getX(), hi, e.getX() - 0.1f, 0, e.getX() + 0.1f, 0, e.getX(), top};
            t.pointValuesToPixel(pts);
            if (err > 0) {
                canvas.drawLine(pts[0], pts[1], pts[2], pts[3], errorPaint);
                canvas.drawLine(pts[4], pts[1], pts[6], pts[1], errorPaint);   // caps
                canvas.drawLine(pts[4], pts[3], pts[6], pts[3], errorPaint);
            }
            // value label (e.g. "4.2 ✓") just above the error bar
            String label = set.getValueFormatter().getBarLabel(e);
            canvas.drawText(label, pts[8], pts[9] - com.github.mikephil.charting.utils.Utils.convertDpToPixel(4f), labelPaint);
        }
    }
}
