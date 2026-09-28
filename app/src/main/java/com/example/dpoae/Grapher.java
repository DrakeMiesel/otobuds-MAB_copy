package com.example.dpoae;

import android.app.Activity;
import android.graphics.Bitmap;
import android.provider.MediaStore;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import com.github.mikephil.charting.charts.BarChart;
import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.data.BarData;
import com.github.mikephil.charting.data.BarDataSet;
import com.github.mikephil.charting.data.BarEntry;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.interfaces.datasets.ILineDataSet;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

public class Grapher {

    public static void graph(ExtendedBarChart barChart, LineChart lineChart, Activity av, ArrayList<BarEntry> data, List<Entry> lineData1, List<Entry>lineData2, boolean ss) {
        av.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                graphHelper(barChart, av, data);
                graphHelper2(av, lineChart, lineData1, lineData2);
                if (Constants.MeasureFragment != null) Constants.MeasureFragment.refreshDetails();

                if (ss) {
                    Constants.vv.setDrawingCacheEnabled(true);
                    Constants.vv.buildDrawingCache(true);

                    Bitmap bb = Constants.vv.getDrawingCache();
                    Bitmap bitmap = Bitmap.createBitmap(bb);
                    Constants.vv.setDrawingCacheEnabled(false);

                    MediaStore.Images.Media.insertImage(
                            Constants.context.getContentResolver(), bitmap, Constants.filename, "");  // Saves the image.
                    Toast.makeText(Constants.context, "Screenshot captured", Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    public static void graphHelper2(Activity av, LineChart lineChart, List<Entry> lineData1, List<Entry>lineData2) {
        LineDataSet data1 = new LineDataSet(lineData1, "Signal");
        data1.setColors(new int[] {av.getColor(R.color.colorPrimaryDark)});
        data1.setCircleColor(av.getColor(R.color.colorPrimaryDark));
        data1.setValueTextSize(15f);
        data1.setDrawCircleHole(true);
        data1.setCircleHoleColor(av.getColor(R.color.colorPrimaryDark));

        LineDataSet data2 = new LineDataSet(lineData2, "Noise floor");
        data2.setColors(new int[] {av.getColor(R.color.colorDarkRed)});
        data2.setCircleColor(av.getColor(R.color.colorDarkRed));
        data2.setValueTextSize(15f);
        data2.setDrawCircleHole(true);
        data2.setCircleHoleColor(av.getColor(R.color.colorDarkRed));

        List<ILineDataSet> data = new ArrayList<>();
        data.add(data1);
        data.add(data2);

        LineData barData = new LineData(data);
        lineChart.setData(barData);
//        barData.setBarWidth(.1f);
        barData.setValueFormatter(new MyValueFormatter());

        lineChart.setDescription(null);    // Hide the description
        lineChart.getAxisRight().setDrawLabels(false);
        lineChart.getAxisRight().setAxisMinimum(-20);
        lineChart.getAxisRight().setAxisMaximum(50);
        lineChart.getAxisLeft().setAxisMinimum(-20);
        lineChart.getAxisLeft().setAxisMaximum(50);

        lineChart.getXAxis().setAxisMinimum(.5f);
        lineChart.getXAxis().setAxisMaximum(6.5f);
        lineChart.getXAxis().setYOffset(-.5f);
        lineChart.getXAxis().setAvoidFirstLastClipping(true);

        lineChart.getXAxis().setPosition(XAxis.XAxisPosition.BOTTOM);
        lineChart.getXAxis().setTextSize(15);
        lineChart.getAxisLeft().setTextSize(15);

        lineChart.getLegend().setEnabled(true);
        lineChart.setContentDescription("Line chart showing Signal (blue) and Noise floor (red) SNR levels by frequency.");

        lineChart.notifyDataSetChanged();
        lineChart.invalidate();
    }

    public static void graphHelper(BarChart barChart, Activity av, ArrayList<BarEntry> data) {
        BarDataSet dataset = new BarDataSet(data,"");

        int[] carray;
        boolean[] passFlags = null;
        if (Constants.complete==null) {
            carray = new int[] {av.getColor(R.color.colorDarkGreen)};
        }
        else {
            carray = new int[Constants.complete.length];
            passFlags = new boolean[Constants.complete.length];
            for (int i = 0; i < Constants.complete.length; i++) {
                boolean passes = Constants.complete[i] || data.get(i).getY() >= Constants.SNR_THRESHS[i];
                passFlags[i] = passes;
                if (passes) {
                    Log.e("justin","colorgreen-"+i);
                    carray[i] = av.getColor(R.color.colorDarkGreen);
                } else {
                    Log.e("justin","colorred-"+i);
                    carray[i] = av.getColor(R.color.colorDarkRed);
                }
            }
        }

        dataset.setColors(carray);
        dataset.setValueTextSize(15f);
        dataset.setValueTextColor(android.graphics.Color.BLACK);
        dataset.setValueFormatter(new MyValueFormatter(passFlags));

        // Build a text summary so screen readers can describe the chart
        StringBuilder desc = new StringBuilder("DPOAE results by frequency.");
        if (passFlags != null && Constants.octaves != null) {
            for (int i = 0; i < passFlags.length && i < data.size(); i++) {
                int freqHz = i < Constants.octaves.size() ? Constants.octaves.get(i) : 0;
                int freqKHz = (int) Math.round(freqHz / 1000.0);
                String snr = String.format(java.util.Locale.US, "%.1f", data.get(i).getY());
                String outcome = passFlags[i] ? "Pass" : "Refer";
                desc.append(" ").append(freqKHz).append(" kHz: ").append(snr).append(" dB, ").append(outcome).append(".");
            }
        }
        barChart.setContentDescription(desc.toString());

        if (barChart instanceof ExtendedBarChart) {
            // The chart draws each value label above its error bar instead.
            ((ExtendedBarChart) barChart).setMeasured(Constants.done);
            ((ExtendedBarChart) barChart).setErrorBars(Constants.snr_err);
            dataset.setDrawValues(false);
        }
        BarData barData = new BarData(dataset);
        barChart.setData(barData);
        barData.setBarWidth(.5f);

        barChart.setDescription(null);    // Hide the description
        barChart.getAxisRight().setDrawLabels(false);
        barChart.getAxisRight().setAxisMinimum(-10);
        barChart.getAxisRight().setAxisMaximum(40);
        barChart.getAxisLeft().setAxisMinimum(-10);
        barChart.getAxisLeft().setAxisMaximum(40);

        barChart.getXAxis().setAxisMinimum(.5f);
        barChart.getXAxis().setAxisMaximum(6.5f);

        barChart.getXAxis().setPosition(XAxis.XAxisPosition.BOTTOM);
        barChart.getXAxis().setYOffset(-.5f);
        barChart.getXAxis().setAvoidFirstLastClipping(true);
        barChart.getXAxis().setTextSize(15);
        barChart.setMinOffset(6f);            // less empty space above the plot
        barChart.setExtraBottomOffset(16f);   // room under the kHz labels
        // Label the axis by frequency (bars sit at f2/1000, e.g. 1.9 for the 2 kHz octave).
        barChart.getXAxis().setGranularity(1f);
        barChart.getXAxis().setLabelCount(7, false);
        barChart.getXAxis().setValueFormatter(new com.github.mikephil.charting.formatter.ValueFormatter() {
            @Override
            public String getAxisLabel(float value, com.github.mikephil.charting.components.AxisBase axis) {
                int k = Math.round(value);
                return k >= 2 && k <= 5 ? k + " kHz" : "";
            }
        });
        // No tap highlight: it darkened the selected bar so it looked like a different result.
        barChart.setHighlightPerTapEnabled(false);
        barChart.setHighlightPerDragEnabled(false);
        barData.setHighlightEnabled(false);
        barChart.getAxisLeft().setTextSize(15);

        barChart.getLegend().setEnabled(false);   // Hide the legend.

        barChart.notifyDataSetChanged();
        barChart.invalidate();
    }
}
