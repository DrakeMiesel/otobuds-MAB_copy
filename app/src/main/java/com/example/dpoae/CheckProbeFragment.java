package com.example.dpoae;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AutomaticGainControl;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import android.widget.EditText;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

public class CheckProbeFragment extends Fragment {

    TextView textView = null;
    SurfaceView surfaceView;
    SurfaceHolder holder;
    Canvas canvas;
    Paint paint;
    View view;
    int phaseIndex;
    volatile boolean isDrawing;
    private RadioButton b1, b2, b3;
    int freqIndex;
    AudioStreamer sp;
    private Listener listener;
    private final int bufferLength = 32768; // also try: 16384 and 65536
    private boolean useCustomFFT = false;
    private volatile boolean isRunning = false;
    private Thread drawLoop;
    private final short[] accumulatedSamples =
        new short[Constants.samplingRate * Constants.CONSTANT_TONE_LENGTH_IN_SECONDS];

    private float vol3a,vol3b,vol1;

    // Tone check: which tones play (for sound level meter calibration).
    private static final int TONE_BOTH = 0, TONE_F1 = 1, TONE_F2 = 2;
    private int toneMode = TONE_BOTH;

    // Probe check (quick/detailed) and saved probe calibrations.
    private ProbeChecker checker;
    private final List<ProbeAnalysis.Result> checkResults = new ArrayList<>();
    private ProbeReport lastReport;
    private VolumeOptimizer optimizer;
    static final String OPTIMIZE_BACKUP = "Before auto-optimize";
    private static final String[] OPTIMIZE_MAX = {"max +3 dB", "max +6 dB", "max +10 dB"};
    private static final double[] OPTIMIZE_MAX_DB = {3, 6, 10};
    private static final Integer[] RUN_CHOICES = {1, 2, 3, 5, 10, 20};
    private static final String[] LENGTH_CHOICES = {"2 s", "4 s", "6 s", "10 s", "All lengths"};
    private static final int[][] LENGTH_VALUES = {{2}, {4}, {6}, {10}, {2, 4, 6, 10}};

    @Override
    public void onStop() {
        if (checker != null) checker.cancel();
        if (optimizer != null) optimizer.cancel();
        this.isRunning = false;
        this.isDrawing = false;
        this.StopSpeakersAndMic();
        if (view != null) ((Button) view.findViewById(R.id.buttonDraw)).setText("Start");
        super.onStop();
    }

    @Override
    public void onDetach() {
        super.onDetach();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
    }

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        //container.removeAllViews();
        view = inflater.inflate(
                R.layout.probe_check,
                container,
                false);
        ((MainActivity) getActivity()).getSupportActionBar().hide();

        surfaceView = view.findViewById(R.id.surfaceView);
        //surfaceView.postInvalidate();
        holder = surfaceView.getHolder();
        holder.getSurface();
        paint = new Paint();
        initView(view);
        final EditText f2ValueTxt = view.findViewById(R.id.f2Value);
        final EditText volumeValueTxt = view.findViewById(R.id.volumeValue);
        final EditText volumeF2te = view.findViewById(R.id.volumeF2v);
        final EditText volumeF1te = view.findViewById(R.id.volumeF1v);
        final Button buttonDraw = view.findViewById(R.id.buttonDraw);
        this.isRunning=true;
        this.isDrawing=false;
        b1 = (RadioButton)view.findViewById(R.id.khz3);
        b2 = (RadioButton)view.findViewById(R.id.khz4);
        b3 = (RadioButton)view.findViewById(R.id.khz5);

        // Find the RadioGroup in the layout. Add a listener to update frequency.
        RadioGroup radioGroup = view.findViewById(R.id.idRadioGroup);
        radioGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                UpdateFreqIndex();

                // Refresh the running params
                if(isDrawing) RunNow();
            }
        });

        f2ValueTxt.setOnEditorActionListener(new TextView.OnEditorActionListener()
        {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId != EditorInfo.IME_ACTION_DONE) {
                    return false;
                }

                Integer vv = tryParseInt(v.getText().toString());
                if (vv == null)
                {
                    v.setText(Constants.f2[freqIndex]+"");
                }
                else
                {
                    Constants.setF2(getActivity(), freqIndex, vv);
                    refreshProfiles();

                    if (isDrawing) RunNow();
                }

                return true;
            }
        });

        volumeValueTxt.setOnEditorActionListener(new TextView.OnEditorActionListener()
        {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId != EditorInfo.IME_ACTION_DONE) {
                    return false;
                }

                int f2 = Constants.octaves.get(freqIndex);
                Float vv = tryParseFloat(v.getText().toString());
                if (vv == null)
                {
                    v.setText(Constants.vol1Lookup.get(f2)+"");
                }
                else
                {
                    // Save the new value in preferences
                    SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(getActivity()).edit();
                    editor.putFloat("volumeValue_" + freqIndex, vv);
                    editor.commit();

                    Constants.vol1Lookup.put(f2, vv);
                    refreshProfiles();

                    // Refresh the running params
                    if (isDrawing) RunNow();
                }

                return true;
            }
        });

        volumeF2te.setOnEditorActionListener(new TextView.OnEditorActionListener()
        {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId != EditorInfo.IME_ACTION_DONE) {
                    return false;
                }

                Float volumeValue = tryParseFloat(v.getText().toString());
                int f2 = Constants.octaves.get(freqIndex);
                if (volumeValue == null)
                {
                    v.setText(Constants.vol3Lookup.get(f2)+"");
                }
                else
                {
                    setToneVolume(false, volumeValue);
                }

                return true;
            }
        });

        volumeF1te.setOnEditorActionListener(new TextView.OnEditorActionListener()
        {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId != EditorInfo.IME_ACTION_DONE) {
                    return false;
                }
                Float volumeValue = tryParseFloat(v.getText().toString());
                int f2 = Constants.octaves.get(freqIndex);
                int f1 = Constants.freqLookup.get(f2);
                if (volumeValue == null) {
                    v.setText(Constants.vol3Lookup.get(f1) + "");
                } else {
                    setToneVolume(true, volumeValue);
                }

                return true;
            }
        });

        buttonDraw.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                isDrawing = !isDrawing;
                if (isDrawing) {
                    buttonDraw.setText("Stop");
                    android.widget.ScrollView panel = CheckProbeFragment.this.view.findViewById(R.id.adjustPanel);
                    panel.post(() -> panel.smoothScrollTo(0, buttonDraw.getTop()));

                    // Refresh the running params
                    RunNow();
                } else {
                    buttonDraw.setText("Start");
                    StopSpeakersAndMic();
                }
            }
        });

        RadioGroup toneModeGroup = view.findViewById(R.id.toneModeGroup);
        toneModeGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                toneMode = checkedId == R.id.toneF1 ? TONE_F1
                        : checkedId == R.id.toneF2 ? TONE_F2 : TONE_BOTH;
                if (isDrawing) RunNow();
            }
        });
        int[] stepIds = {R.id.stepDown1, R.id.stepDown02, R.id.stepUp02, R.id.stepUp1};
        final double[] stepDb = {-1, -0.2, 0.2, 1};
        for (int k = 0; k < stepIds.length; k++) {
            final double db = stepDb[k];
            view.findViewById(stepIds[k]).setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    stepToneVolume(db);
                }
            });
        }

        freqIndex=-1;
        ((RadioButton)view.findViewById(R.id.khz3)).setChecked(true);

        initProbeCheck();

        view.setVisibility(View.VISIBLE);

        surfaceView.setVisibility(View.VISIBLE);
        surfaceView.bringToFront();
        surfaceView.setZOrderOnTop(true);

        startDrawLoop();

        return view;
    }

    // ------------------------------------------------------------------
    // Probe check and saved calibrations

    private void initProbeCheck() {
        final Button buttonDraw = view.findViewById(R.id.buttonDraw);
        RadioGroup modes = view.findViewById(R.id.probeModeGroup);
        modes.setOnCheckedChangeListener((group, id) -> {
            boolean adjust = id == R.id.modeAdjust;
            view.findViewById(R.id.adjustPanel).setVisibility(adjust ? View.VISIBLE : View.GONE);
            view.findViewById(R.id.checkPanel).setVisibility(adjust ? View.GONE : View.VISIBLE);
            // Calibration details in full on Probe check; just "In use: ..." here to leave room for the graph.
            ((TextView) view.findViewById(R.id.profileInfo)).setMaxLines(adjust ? 1 : 10);
            if (!adjust && isDrawing) {           // leave the live tone check running only in its own mode
                isDrawing = false;
                buttonDraw.setText("Start");
                StopSpeakersAndMic();
            }
            if (adjust) {
                freqIndex = -1;                    // refresh the fields from the current calibration
                UpdateFreqIndex();
            }
        });
        view.findViewById(R.id.gotoAdjust).setOnClickListener(v ->
                ((RadioButton) view.findViewById(R.id.modeAdjust)).setChecked(true));

        Spinner runs = view.findViewById(R.id.checkRuns);
        ArrayAdapter<Integer> runAdapter = new ArrayAdapter<>(getActivity(), android.R.layout.simple_spinner_item, RUN_CHOICES);
        runAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        runs.setAdapter(runAdapter);
        runs.setSelection(0);                      // 1 run
        Spinner length = view.findViewById(R.id.checkLength);
        ArrayAdapter<String> lengthAdapter = new ArrayAdapter<>(getActivity(), android.R.layout.simple_spinner_item, LENGTH_CHOICES);
        lengthAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        length.setAdapter(lengthAdapter);
        length.setSelection(2);                    // 6 s, like a measurement

        RadioGroup setup = view.findViewById(R.id.setupGroup);
        setup.setOnCheckedChangeListener((g, id) -> updateSetupHelp());
        updateSetupHelp();

        view.findViewById(R.id.runCheck).setOnClickListener(v ->
                startCheck(LENGTH_VALUES[length.getSelectedItemPosition()], (Integer) runs.getSelectedItem()));
        view.findViewById(R.id.toggleDetails).setOnClickListener(v -> {
            View details = view.findViewById(R.id.checkReport);
            boolean show = details.getVisibility() != View.VISIBLE;
            details.setVisibility(show ? View.VISIBLE : View.GONE);
            ((Button) v).setText(show ? "Hide details" : "Show details");
        });
        view.findViewById(R.id.checkCancel).setOnClickListener(v -> {
            if (checker != null) checker.cancel();
        });

        view.findViewById(R.id.profileLoad).setOnClickListener(v -> loadSelectedProfile());
        view.findViewById(R.id.profileSave).setOnClickListener(v -> saveProfileDialog());
        view.findViewById(R.id.profileDelete).setOnClickListener(v -> deleteSelectedProfile());
        refreshProfiles();

        Spinner maxInc = view.findViewById(R.id.optimizeMax);
        ArrayAdapter<String> maxAdapter = new ArrayAdapter<>(getActivity(), android.R.layout.simple_spinner_item, OPTIMIZE_MAX);
        maxAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        maxInc.setAdapter(maxAdapter);
        maxInc.setSelection(1);                    // +6 dB
        view.findViewById(R.id.optimizeVolumes).setOnClickListener(v -> {
            if (optimizer != null) {
                optimizer.cancel();
            } else {
                confirmOptimize(OPTIMIZE_MAX_DB[maxInc.getSelectedItemPosition()]);
            }
        });
    }

    // ------------------------------------------------------------------
    // Auto-optimize volumes

    private void confirmOptimize(double maxDb) {
        new android.app.AlertDialog.Builder(getActivity())
                .setTitle("Auto-optimize volumes")
                .setMessage(String.format(java.util.Locale.US,
                        "Put the probe in a coupler (no ear).%n%n"
                        + "For each frequency, F1 and F2 are raised together in 1 dB steps (up to +%.0f dB) and "
                        + "recorded after every step. It stops at the first sign of distortion (2f1-f2, 2f2-f1, "
                        + "a new or growing harmonic, compression, or a mic peak over 0.5 FS) and keeps the "
                        + "setting one step below the last clean one.%n%n"
                        + "If a frequency already distorts at its current volume (2f1-f2, 2f2-f1, a harmonic "
                        + "above -40 dBc, or a mic peak over 0.5 FS), it is turned down instead: F1/F2 in 1 dB "
                        + "steps, then Overall, until clean, and kept 1 dB below that.%n%n"
                        + "The current volumes are saved first as \"%s\". Takes about 2-4 minutes.", maxDb, OPTIMIZE_BACKUP))
                .setPositiveButton("Start", (d, w) -> startOptimize(maxDb))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startOptimize(double maxDb) {
        if (checker != null || optimizer != null) return;
        if (isDrawing) {
            isDrawing = false;
            ((Button) view.findViewById(R.id.buttonDraw)).setText("Start");
            StopSpeakersAndMic();
        }
        ProbeProfiles.save(getActivity(), OPTIMIZE_BACKUP, ProbeProfiles.current(), false);
        final Button button = view.findViewById(R.id.optimizeVolumes);
        final TextView status = view.findViewById(R.id.optimizeStatus);
        button.setText("Cancel optimization");
        status.setVisibility(View.VISIBLE);
        for (int id : new int[]{R.id.buttonDraw, R.id.modeCheck, R.id.optimizeMax}) view.findViewById(id).setEnabled(false);
        optimizer = new VolumeOptimizer(getActivity(), maxDb, new VolumeOptimizer.Callback() {
            @Override
            public void onProgress(String what) {
                if (view != null) status.setText(what);
            }

            @Override
            public void onFinished(List<VolumeOptimizer.FreqResult> results, boolean cancelled, String error) {
                optimizer = null;
                if (view == null) return;
                button.setText("Auto-optimize volumes");
                for (int id : new int[]{R.id.buttonDraw, R.id.modeCheck, R.id.optimizeMax}) view.findViewById(id).setEnabled(true);
                StringBuilder msg = new StringBuilder();
                if (error != null) {
                    status.setText("Error: " + error);
                    return;
                }
                if (cancelled) {
                    status.setText("Cancelled; volumes unchanged.");
                    return;
                }
                int changed = 0;
                for (VolumeOptimizer.FreqResult r : results) {
                    if (r.changed) {
                        ProbeProfiles.applyVolumes(getActivity(), r.index, r.baseAfter, r.v1After, r.v2After);
                        changed++;
                        msg.append(String.format(java.util.Locale.US,
                                "%.1f kHz: %+.1f dB%n   F1 %.3f→%.3f  F2 %.3f→%.3f%s%n   %s%n%n",
                                r.f2 / 1000f, r.gainDb, r.v1Before, r.v1After, r.v2Before, r.v2After,
                                Math.abs(r.baseAfter - r.baseBefore) > 1e-4
                                        ? String.format(java.util.Locale.US, "  Overall %.2f→%.2f", r.baseBefore, r.baseAfter) : "",
                                r.stopReason));
                    } else {
                        msg.append(String.format(java.util.Locale.US, "%.1f kHz: unchanged%n   %s%n%n",
                                r.f2 / 1000f, r.stopReason + (r.cleanSteps == 1 ? " (kept 1 step below it)" : "")));
                    }
                }
                msg.append(changed > 0
                        ? "Check the new levels with the sound level meter (targets F1 65, F2 55 dB SPL), "
                          + "then Save (at the top) to keep them. Load \"" + OPTIMIZE_BACKUP + "\" to undo."
                        : "No changes.");
                status.setText(changed > 0 ? "Done: " + changed + " frequencies changed. Not saved yet." : "Done: no changes.");
                freqIndex = -1;
                UpdateFreqIndex();
                refreshProfiles();
                new android.app.AlertDialog.Builder(getActivity())
                        .setTitle("Auto-optimize results")
                        .setMessage(msg.toString().trim())
                        .setPositiveButton("OK", null)
                        .show();
            }
        });
        optimizer.start();
    }

    private boolean openAir() {
        return ((RadioButton) view.findViewById(R.id.setupOpenAir)).isChecked();
    }

    private boolean setupChosen() {
        return ((RadioGroup) view.findViewById(R.id.setupGroup)).getCheckedRadioButtonId() != -1;
    }

    private void updateSetupHelp() {
        TextView help = view.findViewById(R.id.setupHelp);
        if (!setupChosen()) {
            help.setText("Choose where the probe is before running a check.");
            return;
        }
        help.setTextColor(getResources().getColor(R.color.textSecondary, null));
        help.setText(openAir()
                ? "Probe in open air, away from surfaces. Tone levels are much lower than in a tube, so it "
                  + "mainly shows distortion made in the electronics and speakers; compared with this "
                  + "probe's open-air reference. Any 2f1-f2 or 2f2-f1 is the hardware (no ear)."
                : "Probe sealed in a test tube/coupler (no ear). Closest to a measurement; compared with this "
                  + "probe's tube reference. Any 2f1-f2 or 2f2-f1 is the hardware and would fake a response.");
    }

    private void refreshProfiles() {
        Spinner sp = view.findViewById(R.id.profileSpinner);
        List<String> names = ProbeProfiles.names(getActivity());
        ArrayAdapter<String> a = new ArrayAdapter<>(getActivity(), android.R.layout.simple_spinner_item, names);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(a);
        String active = ProbeProfiles.active(getActivity());
        int idx = names.indexOf(active);
        sp.setSelection(Math.max(idx, 0));

        ProbeProfiles.Profile p = ProbeProfiles.get(getActivity(), active);
        StringBuilder info = new StringBuilder("In use: ").append(active);
        if (ProbeProfiles.isModified(getActivity(), active, p)) info.append(" (modified, not saved)");
        if (p != null) {
            info.append(" · saved ").append(java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(p.savedAt)));
            info.append(" · reference: tube ").append(p.refF1 != null ? "yes" : "no")
                    .append(", open air ").append(p.refF1Open != null ? "yes" : "no");
        }
        ProbeProfiles.Profile cur = ProbeProfiles.current();
        info.append("\nf2 ");
        for (int i = 0; i < 4; i++) info.append(i > 0 ? "/" : "").append(cur.f2[i]);
        info.append(" Hz · Overall ");
        for (int i = 0; i < 4; i++) info.append(i > 0 ? "/" : "").append(String.format(java.util.Locale.US, "%.2f", cur.base[i]));
        ((TextView) view.findViewById(R.id.profileInfo)).setText(info);
    }

    private String selectedProfile() {
        Object o = ((Spinner) view.findViewById(R.id.profileSpinner)).getSelectedItem();
        return o == null ? ProbeProfiles.defaultsName() : o.toString();
    }

    private void loadSelectedProfile() {
        String name = selectedProfile();
        if (name.equals(ProbeProfiles.defaultsName())) {
            ProbeProfiles.applyDefaults(getActivity());
        } else {
            ProbeProfiles.Profile p = ProbeProfiles.get(getActivity(), name);
            if (p == null) return;
            ProbeProfiles.apply(getActivity(), name, p);
        }
        freqIndex = -1;
        UpdateFreqIndex();
        refreshProfiles();
        if (isDrawing) RunNow();                    // play the loaded volumes
        Toast.makeText(getActivity(), "Loaded " + name, Toast.LENGTH_SHORT).show();
    }

    private void saveProfileDialog() {
        final EditText input = new EditText(getActivity());
        String active = ProbeProfiles.active(getActivity());
        input.setText(active.equals(ProbeProfiles.defaultsName()) ? "" : active);
        input.setHint("Probe name, e.g. probe-07");
        boolean hasRef = lastReport != null;
        new android.app.AlertDialog.Builder(getActivity())
                .setTitle("Save probe calibration")
                .setMessage(hasRef
                        ? "Saves the current frequencies and volumes, with the last check's tone levels as this probe's "
                          + (lastReport.openAir ? "open-air" : "enclosed-tube") + " reference."
                        : "Saves the current frequencies and volumes. Run a check first to also store reference tone levels.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.equals(ProbeProfiles.defaultsName())) {
                        Toast.makeText(getActivity(), "Enter a name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ProbeProfiles.Profile p = ProbeProfiles.current();
                    ProbeProfiles.Profile old = ProbeProfiles.get(getActivity(), name);
                    if (old != null) {   // keep the other setup's reference when overwriting
                        p.refF1 = old.refF1; p.refF2 = old.refF2;
                        p.refF1Open = old.refF1Open; p.refF2Open = old.refF2Open;
                        p.refLengthSec = old.refLengthSec;
                    }
                    if (hasRef) {
                        if (lastReport.openAir) {
                            p.refF1Open = lastReport.refF1;
                            p.refF2Open = lastReport.refF2;
                        } else {
                            p.refF1 = lastReport.refF1;
                            p.refF2 = lastReport.refF2;
                        }
                        p.refLengthSec = lastReport.refLengthSec;
                    }
                    ProbeProfiles.save(getActivity(), name, p);
                    refreshProfiles();
                    Toast.makeText(getActivity(), "Saved " + name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteSelectedProfile() {
        String name = selectedProfile();
        if (name.equals(ProbeProfiles.defaultsName())) {
            Toast.makeText(getActivity(), "The phone defaults can't be deleted", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(getActivity())
                .setTitle("Delete " + name + "?")
                .setMessage("Removes this saved calibration. The volumes currently in use are not changed.")
                .setPositiveButton("Delete", (d, w) -> {
                    ProbeProfiles.delete(getActivity(), name);
                    refreshProfiles();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startCheck(int[] lengths, int runs) {
        if (checker != null) return;
        if (!setupChosen()) {
            TextView help = view.findViewById(R.id.setupHelp);
            help.setText("Select Enclosed tube or Open air first.");
            help.setTextColor(getResources().getColor(R.color.fail, null));
            Toast.makeText(getActivity(), "Select where the probe is: enclosed tube or open air",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (isDrawing) {
            isDrawing = false;
            ((Button) view.findViewById(R.id.buttonDraw)).setText("Start");
            StopSpeakersAndMic();
        }
        checkResults.clear();
        setChecking(true);
        clearResults();
        final String profile = ProbeProfiles.active(getActivity());
        final ProbeProfiles.Profile reference = ProbeProfiles.get(getActivity(), profile);
        final boolean openAir = openAir();
        checker = new ProbeChecker(getActivity(), lengths, runs, new ProbeChecker.Callback() {
            @Override
            public void onProgress(int done, int total, String what) {
                if (view == null) return;
                ProgressBar pb = view.findViewById(R.id.checkProgress);
                pb.setMax(total);
                pb.setProgress(done);
                ((TextView) view.findViewById(R.id.checkStatus)).setText(what.isEmpty() ? "" : (done + 1) + "/" + total + "  " + what);
            }

            @Override
            public void onResult(ProbeAnalysis.Result result) {
                checkResults.add(result);
            }

            @Override
            public void onFinished(boolean cancelled, String error) {
                checker = null;
                if (view == null) return;
                setChecking(false);
                if (error != null) {
                    ((TextView) view.findViewById(R.id.checkStatus)).setText("Error: " + error);
                    return;
                }
                if (checkResults.isEmpty()) {
                    ((TextView) view.findViewById(R.id.checkStatus)).setText(cancelled ? "Cancelled" : "No results");
                    return;
                }
                showReport(profile, reference, cancelled, openAir);
            }
        });
        checker.start();
    }

    private void clearResults() {
        ((TextView) view.findViewById(R.id.checkVerdict)).setText("");
        ((TextView) view.findViewById(R.id.resultSummary)).setText("");
        ((TextView) view.findViewById(R.id.resultIssues)).setText("");
        ((TextView) view.findViewById(R.id.resultSaved)).setText("");
        ((TextView) view.findViewById(R.id.checkReport)).setText("");
        ((TableLayout) view.findViewById(R.id.resultTable)).removeAllViews();
        view.findViewById(R.id.resultChart).setVisibility(View.GONE);
        view.findViewById(R.id.resultLengthRow).setVisibility(View.GONE);
        view.findViewById(R.id.toggleDetails).setVisibility(View.GONE);
        view.findViewById(R.id.resultCard).setVisibility(View.GONE);
    }

    private static int statusColor(String status) {
        return ProbeReport.PASS.equals(status) ? Color.rgb(27, 127, 59)
                : ProbeReport.WARN.equals(status) ? Color.rgb(178, 106, 0) : Color.rgb(179, 38, 30);
    }

    private void showReport(String profile, ProbeProfiles.Profile reference, boolean cancelled, boolean openAir) {
        lastReport = ProbeReport.build(checkResults, reference, profile, openAir);
        view.findViewById(R.id.resultCard).setVisibility(View.VISIBLE);
        TextView verdict = view.findViewById(R.id.checkVerdict);
        String verdictText = ProbeReport.PASS.equals(lastReport.verdict) ? "PROBE PASS"
                : ProbeReport.FAIL.equals(lastReport.verdict) ? "PROBE FAIL" : lastReport.verdict;
        verdict.setText(verdictText + (cancelled ? " (partial)" : ""));
        verdict.setTextColor(statusColor(lastReport.verdict));

        // Per-length results: default to the longest; a picker if several ran.
        final List<Integer> lengths = new ArrayList<>(lastReport.rows.keySet());
        Spinner picker = view.findViewById(R.id.resultLength);
        List<String> labels = new ArrayList<>();
        for (int l : lengths) labels.add(l + " s tones");
        ArrayAdapter<String> a = new ArrayAdapter<>(getActivity(), android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(a);
        picker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                renderLength(lengths.get(pos), openAir);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        picker.setSelection(lengths.size() - 1);
        view.findViewById(R.id.resultLengthRow).setVisibility(lengths.size() > 1 ? View.VISIBLE : View.GONE);
        if (!lengths.isEmpty()) renderLength(lengths.get(lengths.size() - 1), openAir);

        StringBuilder issues = new StringBuilder();
        if (lastReport.issues.isEmpty()) {
            issues.append("No problems found.");
        } else {
            for (String s : lastReport.issues) issues.append("• ").append(s).append("\n");
        }
        boolean singleRun = true;
        for (ProbeAnalysis.Result r : checkResults) if (r.run > 1) singleRun = false;
        if (singleRun && !ProbeReport.PASS.equals(lastReport.verdict)) {
            issues.append("\nOne run flags noise as a product about 6 % of the time: repeat with 5+ runs to confirm.");
        }
        ((TextView) view.findViewById(R.id.resultIssues)).setText(issues.toString().trim());

        String saved;
        try {
            File f = ProbeReport.saveCsv(getActivity(), checkResults, profile, openAir);
            saved = "Saved " + f.getName();
        } catch (Exception e) {
            saved = "CSV not saved: " + e.getMessage();
        }
        ((TextView) view.findViewById(R.id.resultSaved)).setText(saved);
        ((TextView) view.findViewById(R.id.checkReport)).setText(lastReport.text);
        view.findViewById(R.id.toggleDetails).setVisibility(View.VISIBLE);
        ((TextView) view.findViewById(R.id.checkStatus)).setText("");
    }

    /** Plot + table for one tone length. */
    private void renderLength(int length, boolean openAir) {
        List<ProbeReport.Row> rows = lastReport.rows.get(length);
        if (rows == null) return;
        int runs = rows.isEmpty() ? 0 : rows.get(0).runs;
        ((TextView) view.findViewById(R.id.resultSummary)).setText(String.format(java.util.Locale.US,
                "%s · %d s tones · %d %s · bars: mean SNR%s",
                openAir ? "Open air" : "Enclosed tube", length, runs, runs == 1 ? "run" : "runs",
                runs > 1 ? " ± SD" : ""));
        ProbeCheckChart chart = view.findViewById(R.id.resultChart);
        chart.setRows(rows);
        chart.setVisibility(View.VISIBLE);

        TableLayout table = view.findViewById(R.id.resultTable);
        table.removeAllViews();
        boolean ref = !rows.isEmpty() && rows.get(0).f1VsRef != null;
        table.addView(tableRow(true, Color.TRANSPARENT, "f2", ref ? "f1 / f2 dB\n(vs ref)" : "f1 / f2\ndB",
                "2f1−f2", "2f2−f1", "Result"));
        for (ProbeReport.Row r : rows) {
            String tones = String.format(java.util.Locale.US, "%.1f / %.1f", r.f1Level, r.f2Level);
            if (r.f1VsRef != null) tones += String.format(java.util.Locale.US, "\n(%+.1f / %+.1f)", r.f1VsRef, r.f2VsRef);
            table.addView(tableRow(false, statusColor(r.status),
                    String.format(java.util.Locale.US, "%.1f kHz", r.f2 / 1000f),
                    tones,
                    product(r.dp1Det, r.runs, r.dp1Dbc),
                    product(r.dp2Det, r.runs, r.dp2Dbc),
                    r.status + (r.notes.isEmpty() ? "" : "\n" + String.join(", ", r.notes))));
        }
    }

    /** "n.d." or "-71 dBc\n3/5 runs" for a distortion product. */
    private static String product(int detections, int runs, double dbc) {
        if (detections == 0) return "n.d.";
        return String.format(java.util.Locale.US, "%.0f dBc\n%d/%d runs", dbc, detections, runs);
    }

    private TableRow tableRow(boolean header, int statusColor, String... cells) {
        TableRow row = new TableRow(getActivity());
        int pad = (int) (6 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < cells.length; i++) {
            TextView t = new TextView(getActivity());
            t.setText(cells[i]);
            t.setPadding(pad / 2, pad, pad / 2, pad);
            t.setTextSize(header ? 12 : 13);
            t.setGravity(android.view.Gravity.CENTER);
            if (header) {
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setTextColor(Color.rgb(80, 80, 80));
            } else if (i == cells.length - 1) {
                t.setTextColor(Color.WHITE);
                t.setTypeface(null, android.graphics.Typeface.BOLD);
                t.setBackgroundColor(statusColor);
            } else if ((i == 2 || i == 3) && !cells[i].equals("n.d.")) {
                t.setTextColor(i == 2 ? Color.rgb(179, 38, 30) : Color.rgb(178, 106, 0));   // product present
            }
            row.addView(t);
        }
        row.setBackgroundColor(header ? Color.rgb(240, 240, 240) : Color.TRANSPARENT);
        return row;
    }

    private void setChecking(boolean running) {
        for (int id : new int[]{R.id.runCheck, R.id.checkRuns, R.id.checkLength, R.id.profileLoad, R.id.profileSave,
                R.id.profileDelete, R.id.modeAdjust, R.id.setupTube, R.id.setupOpenAir}) {
            view.findViewById(id).setEnabled(!running);
        }
        view.findViewById(R.id.checkProgress).setVisibility(running ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.checkCancel).setVisibility(running ? View.VISIBLE : View.GONE);
    }

    private void UpdateFreqIndex() {
        // get newFeqIndex from radio button
        int newFreqIndex = 0;
        if (b2.isChecked()) {
            newFreqIndex = 2;
        } else if (b3.isChecked()) {
            newFreqIndex = 3;
        } else if (b1.isChecked()) {
            newFreqIndex = 1;
        } else {
            newFreqIndex = 0;
        }

        if (freqIndex == newFreqIndex) return;

        freqIndex = newFreqIndex;

        int freq = Constants.octaves.get(freqIndex);
        int f1 = Constants.freqLookup.get(freq);
        int f2 = freq;

        final EditText f2ValueTxt = view.findViewById(R.id.f2Value);
        f2ValueTxt.setText(f2 + "");

        final EditText volumeValueTxt = view.findViewById(R.id.volumeValue);
        volumeValueTxt.setText(Constants.vol1Lookup.get(f2) + "");

        final EditText volumeF2te = view.findViewById(R.id.volumeF2v);
        volumeF2te.setText(String.format(java.util.Locale.US, "%.4f", Constants.vol3Lookup.get(f2)));

        final EditText volumeF1te = view.findViewById(R.id.volumeF1v);
        volumeF1te.setText(String.format(java.util.Locale.US, "%.4f", Constants.vol3Lookup.get(f1)));
    }

    private void RunNow()
    {
        int freq = Constants.octaves.get(freqIndex);
        int f1 = Constants.freqLookup.get(freq);
        int f2 = freq;

        this.StopSpeakersAndMic();
        vol3a = toneMode == TONE_F2 ? 0f : Constants.vol3Lookup.get(f1);
        vol3b = toneMode == TONE_F1 ? 0f : Constants.vol3Lookup.get(f2);

        short[] pulse = SignalGenerator.sine2speaker(
                f1,
                f2,
                Constants.samplingRate,
                Constants.CONSTANT_TONE_LENGTH_IN_SECONDS * Constants.samplingRate,
                vol3a,
                vol3b);

        vol1 = Constants.vol1Lookup.get(f2);

        FragmentActivity activity = getActivity();
        if (activity == null) return;

        // Let the volume buttons work.
        activity.setVolumeControlStream(AudioManager.STREAM_MUSIC);

        sp = new AudioStreamer(activity, pulse, Constants.samplingRate * Constants.CONSTANT_TONE_LENGTH_IN_SECONDS * 2,
                Constants.samplingRate, AudioManager.STREAM_SYSTEM, vol1, true);

        sp.play(-1);

        // Start recording the microphone
        listener = new Listener(bufferLength, MicSource.preferred(activity));
        listener.start();
    }

    /**
     * Set the F1 or F2 tone volume for the selected frequency: clamp to 0..1
     * (larger values overflow the 16-bit tone samples), save it with the same
     * key Constants.populateVolume() reads, and apply it to playing tones.
     */
    private void setToneVolume(boolean isF1, float value) {
        value = Math.max(0f, Math.min(1f, value));
        int f2 = Constants.octaves.get(freqIndex);
        int freq = isF1 ? Constants.freqLookup.get(f2) : f2;

        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(getActivity()).edit();
        editor.putFloat((isF1 ? "volumeF1te_" : "volumeF2te_") + freqIndex, value);
        editor.commit();
        Constants.vol3Lookup.put(freq, value);
        refreshProfiles();

        EditText field = view.findViewById(isF1 ? R.id.volumeF1v : R.id.volumeF2v);
        field.setText(String.format(java.util.Locale.US, "%.4f", value));

        if (isDrawing) RunNow();
    }

    /** Scale the tone being checked (F1 only / F2 only) by db decibels. */
    private void stepToneVolume(double db) {
        if (toneMode == TONE_BOTH) {
            Toast.makeText(getActivity(), "Choose F1 only or F2 only to adjust one tone",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        boolean isF1 = toneMode == TONE_F1;
        int f2 = Constants.octaves.get(freqIndex);
        int freq = isF1 ? Constants.freqLookup.get(f2) : f2;
        float value = (float) (Constants.vol3Lookup.get(freq) * Math.pow(10, db / 20));
        if (value > 1f) {
            Toast.makeText(getActivity(), "Tone vol is at 1.0 (maximum); raise Overall vol",
                    Toast.LENGTH_SHORT).show();
        }
        setToneVolume(isF1, value);
    }

    private void StopSpeakersAndMic()
    {
        if (listener != null) {
            listener.stopit();
            listener = null;
        }

        if (sp != null) {
            sp.stopit();
            sp = null;
        }
    }

    private void drawFft() {
        if (listener == null) return;

        // Read the data
        short[] b = listener.getAudio();

        // Draw at the graph's own size (it sits below the controls), rather
        // than a whole-screen buffer that gets squashed into it.
        if (surfaceView.getWidth() > 0 && surfaceView.getHeight() > 0) {
            surfaceView.getHolder().setFixedSize(surfaceView.getWidth(), surfaceView.getHeight());
        }

        canvas = surfaceView.getHolder().lockCanvas();
        if (canvas == null) {
            return;
        }

        float w = canvas.getWidth();
        float h = canvas.getHeight();
        float sp = getResources().getDisplayMetrics().scaledDensity;
        canvas.drawRGB(20, 24, 60);

        UpdateFreqIndex();
        int f2 = Constants.octaves.get(freqIndex);
        int f1 = Constants.freqLookup.get(f2);
        int fOae = Constants.oaeLookup.get(f2);

        // SNRs over the last CONSTANT_TONE_LENGTH seconds, as in a measurement.
        System.arraycopy(
                this.accumulatedSamples,
                b.length,
                this.accumulatedSamples,
                0,
                this.accumulatedSamples.length-b.length);
        System.arraycopy(
                b,
                0,
                this.accumulatedSamples,
                this.accumulatedSamples.length-b.length,
                b.length);
        Constants.done=new boolean[4];
        Signal.work(null, this.accumulatedSamples, f1, f2, freqIndex);
        double snr = Constants.snrs[freqIndex];
        double snrF1 = Constants.snrs_f1[freqIndex];
        double snrF2 = Constants.snrs_f2[freqIndex];

        // Header: one line per tone, colour-matched to its marker line.
        int red = Color.rgb(255, 90, 90), green = Color.rgb(90, 230, 120);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextSize(14 * sp);
        float line = 18 * sp, y0 = 16 * sp;
        String mode = toneMode == TONE_F1 ? "F1 only" : toneMode == TONE_F2 ? "F2 only" : "F1 + F2";
        text.setColor(Color.WHITE);
        canvas.drawText("Playing: " + mode + "    mic: " + MicSource.name(listener.source), 12, y0, text);
        text.setColor(green);
        canvas.drawText(String.format("2f1-f2  %d Hz   SNR %.1f dB", fOae, snr), 12, y0 + line, text);
        text.setColor(red);
        canvas.drawText(String.format("f1  %d Hz   SNR %.1f dB", f1, snrF1), 12, y0 + 2 * line, text);
        canvas.drawText(String.format("f2  %d Hz   SNR %.1f dB", f2, snrF2), 12, y0 + 3 * line, text);

        // Split the rest: spectrum above, time domain below.
        float specTop = y0 + 3 * line + 12 * sp;
        float specBottom = specTop + (h - specTop) * 0.55f;
        float timeTop = specBottom + 48 * sp;   // room for the kHz labels and the time-plot title
        drawSpectrum(b, f1, f2, fOae, red, green, specTop, specBottom, w, sp);
        drawTimeDomain(b, timeTop, h - 6 * sp, w, sp);

        holder.unlockCanvasAndPost(canvas);
    }

    /**
     * Hann-windowed spectrum, 0-6 kHz, in dB relative to its peak. Without the
     * window, leakage skirts from the probe tones bury the 2f1-f2 region.
     */
    private void drawSpectrum(short[] b, int f1, int f2, int fOae, int red, int green,
                              float top, float bottom, float w, float sp) {
        int n = b.length;
        double[] windowed = new double[n];
        for (int i = 0; i < n; i++) {
            windowed[i] = b[i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1)));
        }
        double[] mag = this.useCustomFFT ? new FFT().Fft(windowed) : MeasureFragment.fftnative(windowed, n);

        final double rangeDb = 100;
        final double maxHz = 6000;
        int maxBin = (int) (maxHz / Constants.samplingRate * n);
        double peakDb = -1e9;
        double[] db = new double[maxBin];
        for (int i = 1; i < maxBin; i++) {
            db[i] = 20 * Math.log10(mag[i] + 1e-9);
            if (db[i] > peakDb) peakDb = db[i];
        }
        float left = 44 * sp, plotW = w - left - 8;
        float plotH = bottom - top;

        Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        grid.setColor(Color.argb(90, 255, 255, 255));
        grid.setStrokeWidth(1);
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setColor(Color.argb(200, 255, 255, 255));
        label.setTextSize(11 * sp);
        for (int d = 0; d <= rangeDb; d += 20) {
            float y = top + (float) (d / rangeDb) * plotH;
            canvas.drawLine(left, y, left + plotW, y, grid);
            canvas.drawText(d == 0 ? "0 dB" : "-" + d, 4, y + 4 * sp, label);
        }
        for (int k = 0; k <= 6; k++) {
            float x = left + (float) (k * 1000 / maxHz) * plotW;
            canvas.drawLine(x, top, x, bottom, grid);
            String tick = k + "k";
            float tw = label.measureText(tick);
            canvas.drawText(tick, Math.min(x - tw / 2, w - tw - 2), bottom + 14 * sp, label);
        }

        // Tone markers: transmitted f1/f2 in red, expected 2f1-f2 in green.
        Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
        marker.setStrokeWidth(2);
        int[] freqs = {f1, f2, fOae};
        int[] colors = {red, red, green};
        for (int k = 0; k < freqs.length; k++) {
            float x = left + (float) (freqs[k] / maxHz) * plotW;
            marker.setColor(colors[k]);
            canvas.drawLine(x, top, x, bottom, marker);
        }

        // Peak-hold decimation so narrow tones survive several bins per pixel.
        Paint trace = new Paint(Paint.ANTI_ALIAS_FLAG);
        trace.setColor(Color.rgb(110, 200, 255));   // distinct from the red/green markers
        trace.setStrokeWidth(2.5f);
        trace.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        int cols = (int) plotW;
        for (int c = 0; c < cols; c++) {
            int i0 = Math.max(1, (int) ((long) c * maxBin / cols));
            int i1 = Math.max(i0 + 1, (int) ((long) (c + 1) * maxBin / cols));
            double v = -1e9;
            for (int i = i0; i < i1 && i < maxBin; i++) v = Math.max(v, db[i]);
            double rel = Math.max(-rangeDb, Math.min(0, v - peakDb));
            float y = top + (float) (-rel / rangeDb) * plotH;
            if (c == 0) path.moveTo(left + c, y); else path.lineTo(left + c, y);
        }
        canvas.drawPath(path, trace);
    }

    /** Last 5 ms of mic input against full scale, to spot clipping (flat tops). */
    private void drawTimeDomain(short[] b, float top, float bottom, float w, float sp) {
        int peak = 0, clipped = 0;
        for (short v : b) {
            int a = Math.abs((int) v);
            if (a > peak) peak = a;
            if (a >= 32700) clipped++;
        }
        boolean clipping = clipped > 0;
        double peakFs = peak / 32768.0;
        double peakDbfs = peak > 0 ? 20 * Math.log10(peakFs) : -120;

        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setTextSize(13 * sp);
        label.setColor(clipping ? Color.rgb(255, 80, 80) : Color.WHITE);
        canvas.drawText(String.format("Mic input, last 5 ms   peak %.2f FS (%.1f dBFS)%s",
                peakFs, peakDbfs, clipping ? "  CLIPPING" : ""), 12, top - 8 * sp, label);

        float mid = (top + bottom) / 2, half = (bottom - top) / 2;
        Paint fullScale = new Paint();
        fullScale.setColor(Color.argb(160, 255, 80, 80));
        fullScale.setStrokeWidth(2);
        canvas.drawLine(0, top, w, top, fullScale);
        canvas.drawLine(0, bottom, w, bottom, fullScale);
        Paint zero = new Paint();
        zero.setColor(Color.argb(90, 255, 255, 255));
        canvas.drawLine(0, mid, w, mid, zero);

        int n = Math.min(b.length, Constants.samplingRate / 200);
        Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
        wave.setColor(clipping ? Color.rgb(255, 80, 80) : Color.rgb(255, 220, 90));
        wave.setStrokeWidth(2.5f);
        wave.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        for (int i = 0; i < n; i++) {
            float x = (float) i / (n - 1) * w;
            float y = mid - b[b.length - n + i] / 32768f * half;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        canvas.drawPath(path, wave);
    }

    public void checkAction(int c, boolean isChecked) {
        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(getActivity()).edit();
        Log.e("asdf", "checkaction " + c + "," + isChecked);
        if (c == 1) {
            Log.e("asdf", "set check0 to " + isChecked);
            editor.putBoolean("check0", isChecked);
            Constants.freqs[0] = isChecked;
        } else if (c == 2) {
            editor.putBoolean("check1", isChecked);
            Constants.freqs[1] = isChecked;
        } else if (c == 3) {
            editor.putBoolean("check2", isChecked);
            Constants.freqs[2] = isChecked;
        } else if (c == 4) {
            editor.putBoolean("check3", isChecked);
            Constants.freqs[3] = isChecked;
        }
        for (int i = 0; i < Constants.freqs.length; i++) {
            Log.e("asdf", i + ":" + Constants.freqs[i]);
        }
        editor.commit();
    }

    public void initView(View view) {
        Log.e("asdf", "SET CHECKED ");
    }

    @Override
    public void onResume() {
        super.onResume();
        Constants.CurrentFragment = this;
        Constants.CheckProbeFragment = this;
        this.isRunning=true;
        this.isDrawing=false;
        // onStop ends the loop (screen off, app switch); start it again or the graph stays blank.
        startDrawLoop();
    }

    /** Redraws the live graph every 200 ms while isDrawing; runs until onStop. */
    private void startDrawLoop() {
        if (drawLoop != null && drawLoop.isAlive()) return;
        isRunning = true;
        drawLoop = new Thread(() -> {
            while (isRunning) {
                if (isDrawing) {
                    FragmentActivity activity = getActivity();
                    if (activity != null) activity.runOnUiThread(() -> {
                        if (isDrawing && view != null) drawFft();
                    });
                }
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        drawLoop.start();
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        Constants.CurrentFragment = this;
        Constants.CheckProbeFragment = this;
        this.isRunning=true;
        this.isDrawing=false;
    }

    private static Integer tryParseInt(String input) {
        try {
            return Integer.parseInt(input);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float tryParseFloat(String input) {
        try {
            return Float.parseFloat(input);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private class Listener extends Thread {
        private AudioRecord rec;
        int minbuffersize;
        private boolean recording;
        private ReentrantLock audioBufferLock;
        short[] buffer;
        int tail;

        final int source;

        public Listener(int bufLen, int source) {
            this.source = source;
            minbuffersize = AudioRecord.getMinBufferSize(
                    Constants.samplingRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);

            rec = new AudioRecord(
                    source,
                    Constants.samplingRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minbuffersize);

            MicSource.disableEffects(rec.getAudioSessionId(), false);

            this.tail = 0;
            this.buffer = new short[bufLen];
            this.audioBufferLock = new ReentrantLock();
        }

        public short[] getAudio() {
            this.audioBufferLock.lock();
            short[] b;
            try {
                if (this.tail == 0) {
                    return this.buffer.clone();
                }

                b = new short[this.buffer.length];
                int start = this.tail;
                System.arraycopy(this.buffer, start, b, 0, this.buffer.length - start);
                System.arraycopy(this.buffer, 0, b, this.buffer.length - start, start);
            } finally {
                this.audioBufferLock.unlock();
            }
            return b;
        }

        public void run() {
            int bytesread;
            rec.startRecording();
            recording = true;
            short[] temp = new short[minbuffersize];
            while (recording) {
                bytesread = rec.read(temp, 0, minbuffersize);

                this.audioBufferLock.lock();
                try {
                    for (int i = 0; i < bytesread; i++) {
                        this.buffer[this.tail] = temp[i];
                        this.tail = (this.tail + 1) % this.buffer.length;
                    }
                } finally {
                    this.audioBufferLock.unlock();
                }
            }
        }

        public void stopit() {
            if (rec.getState() == AudioRecord.STATE_INITIALIZED ||
                    rec.getState() == AudioRecord.RECORDSTATE_RECORDING) {
                rec.stop();
            }

            recording = false;

            rec.release();
        }
    }

    private class FFT {

        public double[] Fft(double[] in) {
            Complex[] out = new Complex[in.length];
            for (int i = 0; i < in.length; i++) {
                out[i] = new Complex(in[i], (double)0.0);
            }

            // fft(out);
            fft2(out);
            for (int i = 0; i < in.length; i++) {
                in[i] = Math.sqrt(out[i].re * out[i].re + out[i].im * out[i].im);
            }

            return in;
        }

        public  void fft2(Complex[] buffer)
        {
            for (int i = 1; i < buffer.length; i++)
            {
                int j = BitReverse(i, buffer.length);
                if (j > i) {
                    // (buffer[j], buffer[i]) =(buffer[i], buffer[j]);
                    Complex tmp=buffer[j];
                    buffer[j]=buffer[i];
                    buffer[i]=tmp;
                }
            }

            for (int i = 1; i <= buffer.length / 2; i *= 2)
            {
                double mult1 = -Math.PI / i;
                for (int j = 0; j < buffer.length; j += (i * 2))
                {
                    for (int k = 0; k < i; k++)
                    {
                        int evenI = j + k;
                        int oddI = j + k + i;
                        Complex temp = new Complex(Math.cos(mult1 * k), Math.sin(mult1 * k));
                        //temp *= buffer[oddI];
                        temp = new Complex(temp.re*buffer[oddI].re-temp.im*buffer[oddI].im, temp.re*buffer[oddI].im+temp.im*buffer[oddI].re);
                        //buffer[oddI] = buffer[evenI] - temp;
                        buffer[oddI] = new Complex(buffer[evenI].re - temp.re,buffer[evenI].im - temp.im);
                        // buffer[evenI] += temp;
                        buffer[evenI] = new Complex(buffer[evenI].re + temp.re,buffer[evenI].im + temp.im);

                    }
                }
            }
        }

        private int BitReverse(int value, int maxValue)
        {
            int maxBitCount = (int)(Math.log(maxValue)/Math.log(2));
            int output = value;
            int bitCount = maxBitCount - 1;

            value >>= 1;
            while (value > 0)
            {
                output = (output << 1) | (value & 1);
                bitCount -= 1;
                value >>= 1;
            }

            return (output << bitCount) & ((1 << maxBitCount) - 1);
        }

        // Compute the FFT of an array of complex numbers
        public void fft(Complex[] x) {
            int n = x.length;

            // Base case
            if (n == 1) return;

            // Check if n is a power of 2
            if (Integer.bitCount(n) != 1) {
                throw new IllegalArgumentException("Length of x must be a power of 2");
            }

            // Divide
            Complex[] even = new Complex[n / 2];
            Complex[] odd = new Complex[n / 2];
            for (int i = 0; i < n / 2; i++) {
                even[i] = x[2 * i];
                odd[i] = x[2 * i + 1];
            }

            // Conquer
            fft(even);
            fft(odd);

            // Combine
            for (int k = 0; k < n / 2; k++) {
                double kth = -2 * k * Math.PI / n;
                Complex wk = new Complex(Math.cos(kth), Math.sin(kth));
                x[k] = even[k].plus(wk.times(odd[k]));
                x[k + n / 2] = even[k].minus(wk.times(odd[k]));
            }
        }

        // Complex number class
        public class Complex {
            private final double re;   // real part
            private final double im;   // imaginary part

            public Complex(double real, double imag) {
                re = real;
                im = imag;
            }

            public Complex plus(Complex b) {
                return new Complex(this.re + b.re, this.im + b.im);
            }

            public Complex minus(Complex b) {
                return new Complex(this.re - b.re, this.im - b.im);
            }

            public Complex times(Complex b) {
                return new Complex(this.re * b.re - this.im * b.im, this.re * b.im + this.im * b.re);
            }

            @Override
            public String toString() {
                if (im == 0) return re + "";
                return re + " " + im;
            }
        }
    }
}
