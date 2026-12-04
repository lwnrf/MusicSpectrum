package com.music.spectrum;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity implements AudioEngine.Listener {
    private static final int REQUEST_PERMISSION = 20;
    private static final int REQUEST_MUSIC = 21;
    private static final int REQUEST_FOLDER = 22;
    private static final String PREFS = "spectrum_settings";
    private static final String KEY_SENSITIVITY = "sensitivity";
    private static final String KEY_BARS = "bars";
    private static final String KEY_SMOOTHING = "smoothing";
    private static final String KEY_STYLE = "style";
    private static final String KEY_MODE = "play_mode";
    private static final String KEY_PLAYLIST = "playlist";
    private static final String KEY_INDEX = "track_index";
    private static final String KEY_SOURCE = "source";
    private static final long CONTROL_TIMEOUT_MS = 9000L;
    private static final int MAX_SCAN_FILES = 800;
    private static final AudioEngine.Mode[] MODES = {
            AudioEngine.Mode.SINGLE,
            AudioEngine.Mode.LOOP,
            AudioEngine.Mode.SHUFFLE
    };
    private static final String[] AUDIO_EXTENSIONS = {
            "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "amr", "wma", "mid", "midi"
    };

    private final Handler controlsHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsAction = this::hideControls;
    private final List<TextView> styleChips = new ArrayList<>();

    private SharedPreferences preferences;
    private AudioEngine audioEngine;
    private SpectrumView spectrumView;
    private LinearLayout controlPanel;
    private LinearLayout fixedAreaRef;
    private LinearLayout rightPanelRef;
    private ScrollView styleScroll;
    private SpectrumView previewView;
    private Button microphoneButton;
    private Button musicButton;
    private Button folderButton;
    private Button systemButton;
    private Button previousButton;
    private Button playButton;
    private Button nextButton;
    private Button modeButton;
    private TextView playlistTitle;
    private ListView playlistView;
    private PlaylistAdapter playlistAdapter;
    private SeekBar sensitivitySeek;
    private SeekBar barsSeek;
    private SeekBar smoothingSeek;
    private SeekBar progressSeek;
    private TextView progressLabel;
    private TextView sensitivityLabel;
    private TextView barsLabel;
    private TextView smoothingLabel;

    private Runnable pendingPermissionAction;
    private int styleIndex;
    private boolean controlsVisible;
    private boolean viewsReady;
    private boolean scanning;
    private boolean firstStart = true;
    private boolean suppressResume;
    private boolean permissionFlowActive;
    private boolean wasActiveBeforeStop;
    private int lastPersistedIndex = -2;
    private String lastPlaylistSignature = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        audioEngine = new AudioEngine(this, this);
        buildInterface();
        applySavedSettings();
        restorePlaylist();
        enterFullscreen();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    this::handleBack
            );
        }
        startSavedSource();
    }

    private void buildInterface() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        spectrumView = new SpectrumView(this);
        spectrumView.setOnClickListener(view -> {
            if (controlsVisible) {
                hideControls();
            } else {
                showControls();
            }
        });
        root.addView(spectrumView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        controlPanel = new LinearLayout(this);
        controlPanel.setOrientation(LinearLayout.VERTICAL);
        controlPanel.setClipToOutline(true);
        GradientDrawable panelBackground = new GradientDrawable();
        panelBackground.setColor(0xF50A0F16);
        panelBackground.setCornerRadius(dp(22));
        panelBackground.setStroke(dp(1), 0x33FFFFFF);
        controlPanel.setBackground(panelBackground);

        // 固定区域：标题、按钮、播放列表（始终可见）
        LinearLayout fixedArea = new LinearLayout(this);
        fixedAreaRef = fixedArea;
        fixedArea.setOrientation(LinearLayout.VERTICAL);
        fixedArea.setPadding(dp(18), dp(10), dp(18), 0);
        controlPanel.addView(fixedArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = textView("频谱控制", 16, 0xFFE8F2FA);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(32), 1f));
        TextView hint = textView(getString(R.string.panel_hint), 11, 0xFF6E8294);
        hint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        header.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(32)
        ));
        fixedArea.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(32)
        ));

        LinearLayout sourceRow = new LinearLayout(this);
        sourceRow.setOrientation(LinearLayout.HORIZONTAL);
        fixedArea.addView(sourceRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(38)
        ));
        microphoneButton = controlButton("麦克风");
        musicButton = controlButton("文件");
        folderButton = controlButton("文件夹");
        systemButton = controlButton("系统");
        sourceRow.addView(microphoneButton, weightedButtonParams(0, dp(2)));
        sourceRow.addView(musicButton, weightedButtonParams(dp(4), dp(2)));
        sourceRow.addView(folderButton, weightedButtonParams(dp(4), dp(2)));
        sourceRow.addView(systemButton, weightedButtonParams(dp(4), 0));

        LinearLayout transportRow = new LinearLayout(this);
        transportRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams transportParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42)
        );
        transportParams.topMargin = dp(8);
        fixedArea.addView(transportRow, transportParams);
        previousButton = controlButton("上一曲");
        playButton = controlButton("播放");
        nextButton = controlButton("下一曲");
        playButton.setTextColor(0xFF031014);
        transportRow.addView(previousButton, weightedButtonParams(0, dp(4)));
        transportRow.addView(playButton, weightedButtonParams(dp(8), dp(4)));
        transportRow.addView(nextButton, weightedButtonParams(dp(8), 0));

        modeButton = controlButton("播放模式");
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(34)
        );
        modeParams.topMargin = dp(6);
        fixedArea.addView(modeButton, modeParams);

        // 播放进度条：可拖动控制播放进度
        LinearLayout progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams progressRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(30)
        );
        progressRowParams.topMargin = dp(4);
        fixedArea.addView(progressRow, progressRowParams);

        progressLabel = textView("00:00 / 00:00", 11, 0xFF9FB3C4);
        progressLabel.setMinWidth(dp(90));
        progressRow.addView(progressLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        progressSeek = new SeekBar(this);
        progressSeek.setMax(1000);
        progressSeek.setPadding(dp(8), 0, 0, 0);
        progressRow.addView(progressSeek, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ));

        playlistTitle = textView(getString(R.string.playlist_title, 0), 13, 0xFF9FB3C4);
        LinearLayout.LayoutParams playlistTitleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(34)
        );
        playlistTitleParams.topMargin = dp(6);
        fixedArea.addView(playlistTitle, playlistTitleParams);

        playlistView = new ListView(this);
        playlistView.setDivider(null);
        playlistView.setDividerHeight(0);
        playlistView.setVerticalScrollBarEnabled(false);
        playlistView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        playlistView.setCacheColorHint(Color.TRANSPARENT);
        playlistView.setSelector(android.R.color.transparent);
        playlistAdapter = new PlaylistAdapter();
        playlistView.setAdapter(playlistAdapter);
        playlistView.setOnItemClickListener((parent, view, position, id) ->
                requestPermissionThen(() -> audioEngine.playIndex(position)));
        fixedArea.addView(playlistView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42) * playlistRows()
        ));

        // 频谱预览区：固定在播放列表下方（竖屏）或顶部（横屏），不随样式滚动
        previewView = new SpectrumView(this);
        previewView.setPreviewMode(true);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(100)
        );
        previewParams.topMargin = dp(8);
        fixedArea.addView(previewView, previewParams);

        // 可滚动区域：样式选择和滑块（与播放列表同时可见，独立滚动）
        styleScroll = new ScrollView(this);
        styleScroll.setVerticalScrollBarEnabled(false);
        LinearLayout stylePanel = new LinearLayout(this);
        stylePanel.setOrientation(LinearLayout.VERTICAL);
        stylePanel.setPadding(dp(18), 0, dp(18), dp(18));
        styleScroll.addView(stylePanel, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        // 右栏容器：横屏时包含预览区和样式滚动区
        rightPanelRef = new LinearLayout(this);
        rightPanelRef.setOrientation(LinearLayout.VERTICAL);
        rightPanelRef.addView(styleScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0, 1f
        ));
        controlPanel.addView(rightPanelRef, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                styleAreaHeight()
        ));

        TextView styleTitle = textView(getString(R.string.style_title, SpectrumStyles.COUNT), 13, 0xFF9FB3C4);
        LinearLayout.LayoutParams styleTitleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(32)
        );
        styleTitleParams.topMargin = dp(10);
        stylePanel.addView(styleTitle, styleTitleParams);
        buildStyleChips(stylePanel);

        sensitivitySeek = new SeekBar(this);
        sensitivitySeek.setMax(200);
        sensitivityLabel = addSeekRow(stylePanel, "灵敏度", sensitivitySeek);
        barsSeek = new SeekBar(this);
        barsSeek.setMax(72);
        barsLabel = addSeekRow(stylePanel, "柱条数量", barsSeek);
        smoothingSeek = new SeekBar(this);
        smoothingSeek.setMax(90);
        smoothingLabel = addSeekRow(stylePanel, "动画平滑度", smoothingSeek);

        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams controlsParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (screenHeight * 0.92f),
                Gravity.BOTTOM
        );
        int margin = dp(12);
        controlsParams.setMargins(margin, margin, margin, margin);
        root.addView(controlPanel, controlsParams);
        controlPanel.setVisibility(View.GONE);
        setContentView(root);
        updateLayoutDirection();

        microphoneButton.setOnClickListener(view -> requestPermissionThen(this::startMicrophone));
        musicButton.setOnClickListener(view -> requestPermissionThen(this::openMusicPicker));
        folderButton.setOnClickListener(view -> requestPermissionThen(this::openFolderPicker));
        systemButton.setOnClickListener(view -> requestPermissionThen(this::startSystemAudio));
        previousButton.setOnClickListener(view -> requestPermissionThen(audioEngine::previous));
        nextButton.setOnClickListener(view -> requestPermissionThen(audioEngine::next));
        playButton.setOnClickListener(view -> onPlayClicked());
        modeButton.setOnClickListener(view -> cycleMode());
        bindSettingListeners();
        viewsReady = true;
        updatePlaybackState();
    }

    private void buildStyleChips(LinearLayout panel) {
        int rows = (SpectrumStyles.COUNT + 3) / 4;
        for (int row = 0; row < rows; row++) {
            LinearLayout rowLayout = new LinearLayout(this);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(48)
            );
            rowParams.topMargin = dp(4);
            panel.addView(rowLayout, rowParams);
            for (int column = 0; column < 4; column++) {
                int index = row * 4 + column;
                if (index >= SpectrumStyles.COUNT) {
                    break;
                }
                TextView chip = new TextView(this);
                chip.setText(SpectrumStyles.ALL[index].name);
                chip.setTextSize(11);
                chip.setTextColor(0xFFFFFFFF);
                chip.setGravity(Gravity.CENTER);
                chip.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
                chip.setClickable(true);
                chip.setFocusable(true);
                LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(0, dp(46), 1f);
                chipParams.leftMargin = column == 0 ? 0 : dp(6);
                chipParams.rightMargin = column == 3 ? 0 : dp(6);
                chip.setOnClickListener(view -> selectStyle(index));
                styleChips.add(chip);
                rowLayout.addView(chip, chipParams);
            }
        }
        refreshStyleChips();
    }

    private void selectStyle(int index) {
        styleIndex = index;
        spectrumView.setStyleIndex(index);
        if (previewView != null) {
            previewView.setStyleIndex(index);
            previewView.setActive(true);
        }
        preferences.edit().putInt(KEY_STYLE, index).apply();
        refreshStyleChips();
        scheduleControlsHide();
    }

    private void refreshStyleChips() {
        for (int i = 0; i < styleChips.size(); i++) {
            TextView chip = styleChips.get(i);
            SpectrumStyles.Style style = SpectrumStyles.ALL[i];
            GradientDrawable background = new GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    style.colors
            );
            background.setCornerRadius(dp(10));
            boolean selected = i == styleIndex;
            background.setStroke(dp(selected ? 2 : 1), selected ? 0xFFFFFFFF : 0x26FFFFFF);
            chip.setBackground(background);
            chip.setAlpha(selected ? 1f : 0.6f);
        }
    }

    private void applySavedSettings() {
        float sensitivity = preferences.getFloat(KEY_SENSITIVITY, 1.2f);
        int bars = preferences.getInt(KEY_BARS, 32);
        int smoothing = preferences.getInt(KEY_SMOOTHING, 45);
        styleIndex = Math.max(0, Math.min(SpectrumStyles.COUNT - 1, preferences.getInt(KEY_STYLE, 0)));
        int modeIndex = Math.max(0, Math.min(MODES.length - 1, preferences.getInt(KEY_MODE, 1)));

        viewsReady = false;
        spectrumView.setSensitivity(sensitivity);
        spectrumView.setBarCount(bars);
        spectrumView.setSmoothing(smoothing / 100f);
        spectrumView.setStyleIndex(styleIndex);
        if (previewView != null) {
            previewView.setStyleIndex(styleIndex);
            previewView.setSensitivity(sensitivity);
            previewView.setBarCount(Math.min(bars, 48));
            previewView.setSmoothing(smoothing / 100f);
            previewView.setActive(true);
        }
        sensitivitySeek.setProgress(Math.round((sensitivity - 0.5f) * 100f));
        barsSeek.setProgress(bars - 24);
        smoothingSeek.setProgress(smoothing);
        audioEngine.setMode(MODES[modeIndex]);
        viewsReady = true;
        refreshStyleChips();
        updateSettingLabels();
        updateModeButton();
    }

    private void bindSettingListeners() {
        sensitivitySeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!viewsReady) {
                    return;
                }
                float value = 0.5f + progress / 100f;
                spectrumView.setSensitivity(value);
                preferences.edit().putFloat(KEY_SENSITIVITY, value).apply();
                updateSettingLabels();
            }
        });
        barsSeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!viewsReady) {
                    return;
                }
                int value = progress + 24;
                spectrumView.setBarCount(value);
                preferences.edit().putInt(KEY_BARS, value).apply();
                updateSettingLabels();
            }
        });
        smoothingSeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!viewsReady) {
                    return;
                }
                spectrumView.setSmoothing(progress / 100f);
                preferences.edit().putInt(KEY_SMOOTHING, progress).apply();
                updateSettingLabels();
            }
        });
        progressSeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    int duration = audioEngine.getDuration();
                    if (duration > 0) {
                        audioEngine.seekTo((int) (progress * duration / 1000L));
                    }
                }
            }
        });
    }

    private void updateSettingLabels() {
        float sensitivity = 0.5f + sensitivitySeek.getProgress() / 100f;
        sensitivityLabel.setText(getString(R.string.sensitivity_value, Math.round(sensitivity * 100f)));
        barsLabel.setText(getString(R.string.bars_value, barsSeek.getProgress() + 24));
        smoothingLabel.setText(getString(R.string.smoothing_value, smoothingSeek.getProgress()));
    }

    private void cycleMode() {
        int current = modeIndexOf(audioEngine.getMode());
        AudioEngine.Mode next = MODES[(current + 1) % MODES.length];
        audioEngine.setMode(next);
        preferences.edit().putInt(KEY_MODE, modeIndexOf(next)).apply();
        updateModeButton();
        scheduleControlsHide();
    }

    private void updateModeButton() {
        if (modeButton == null) {
            return;
        }
        AudioEngine.Mode mode = audioEngine.getMode();
        modeButton.setText(getString(R.string.mode_label, getString(modeLabelRes(mode))));
    }

    private int modeIndexOf(AudioEngine.Mode mode) {
        for (int i = 0; i < MODES.length; i++) {
            if (MODES[i] == mode) {
                return i;
            }
        }
        return 1;
    }

    private int modeLabelRes(AudioEngine.Mode mode) {
        switch (mode) {
            case SINGLE:
                return R.string.mode_single;
            case SHUFFLE:
                return R.string.mode_shuffle;
            case LOOP:
            default:
                return R.string.mode_loop;
        }
    }

    private void onPlayClicked() {
        if (audioEngine.isMicRunning() || audioEngine.isSystemRunning()) {
            audioEngine.stopAll();
            spectrumView.setActive(false);
            return;
        }
        if (audioEngine.hasLocal()) {
            requestPermissionThen(audioEngine::toggleLocal);
            return;
        }
        requestPermissionThen(this::openMusicPicker);
    }

    private void startMicrophone() {
        audioEngine.startMicrophone();
        preferences.edit().putString(KEY_SOURCE, "mic").apply();
        scheduleControlsHide();
    }

    private void startSystemAudio() {
        audioEngine.startSystemAudio();
        preferences.edit().putString(KEY_SOURCE, "system").apply();
        scheduleControlsHide();
    }

    private void startSavedSource() {
        List<AudioEngine.Track> saved = audioEngine.getPlaylist();
        boolean hasSaved = !saved.isEmpty();
        String source = preferences.getString(KEY_SOURCE, "mic");
        requestPermissionThen(() -> {
            if (hasSaved && "local".equals(source)) {
                audioEngine.playIndex(audioEngine.getCurrentIndex());
            } else if ("system".equals(source)) {
                startSystemAudio();
            } else {
                startMicrophone();
            }
        });
    }

    private void openMusicPicker() {
        suppressResume = true;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_MUSIC);
        } catch (ActivityNotFoundException exception) {
            suppressResume = false;
            onError("未找到可用的文件选择器");
        }
    }

    private void openFolderPicker() {
        suppressResume = true;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_FOLDER);
        } catch (ActivityNotFoundException exception) {
            suppressResume = false;
            onError("未找到可用的文件夹选择器");
        }
    }

    private void requestPermissionThen(Runnable action) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action.run();
            return;
        }
        pendingPermissionAction = action;
        permissionFlowActive = true;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSION) {
            return;
        }
        permissionFlowActive = false;
        Runnable action = pendingPermissionAction;
        pendingPermissionAction = null;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (action != null) {
                action.run();
            }
        } else {
            showControls();
            Toast.makeText(this, "频谱分析需要音频采集权限，本地音乐同样需要此权限", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        suppressResume = false;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQUEST_MUSIC) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // 部分文件提供方只授权本次读取，仍可正常播放。
            }
            List<AudioEngine.Track> single = new ArrayList<>();
            single.add(new AudioEngine.Track(uri, displayName(uri)));
            audioEngine.setPlaylist(single, 0, true);
            lastPlaylistSignature = "";
            persistPlaylist();
            showControls();
        } else if (requestCode == REQUEST_FOLDER) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // 部分提供方不支持持久授权，本次会话内仍可播放。
            }
            scanFolderAsync(uri);
        }
    }

    private String displayName(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty()) {
            return "本地音乐";
        }
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return stripExtension(name);
    }

    private void scanFolderAsync(Uri treeUri) {
        if (scanning) {
            return;
        }
        scanning = true;
        folderButton.setEnabled(false);
        folderButton.setText("扫描中");
        Toast.makeText(this, R.string.scanning, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            List<AudioEngine.Track> tracks = scanFolder(treeUri);
            runOnUiThread(() -> {
                scanning = false;
                folderButton.setEnabled(true);
                folderButton.setText("文件夹");
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (tracks.isEmpty()) {
                    Toast.makeText(this, R.string.scan_empty, Toast.LENGTH_LONG).show();
                    return;
                }
                audioEngine.setPlaylist(tracks, 0, true);
                lastPlaylistSignature = "";
                persistPlaylist();
                updatePlaybackState();
                showControls();
                Toast.makeText(this, getString(R.string.scan_found, tracks.size()), Toast.LENGTH_SHORT).show();
            });
        }, "FolderScan").start();
    }

    private List<AudioEngine.Track> scanFolder(Uri treeUri) {
        List<AudioEngine.Track> tracks = new ArrayList<>();
        try {
            String rootId = DocumentsContract.getTreeDocumentId(treeUri);
            ArrayDeque<String> ids = new ArrayDeque<>();
            ArrayDeque<Integer> depths = new ArrayDeque<>();
            ids.add(rootId);
            depths.add(0);
            int visited = 0;
            while (!ids.isEmpty() && visited < 3000 && tracks.size() < MAX_SCAN_FILES) {
                String documentId = ids.removeFirst();
                int depth = depths.removeFirst();
                visited++;
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId);
                try (Cursor cursor = getContentResolver().query(children, new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                }, null, null, null)) {
                    if (cursor == null) {
                        continue;
                    }
                    while (cursor.moveToNext()) {
                        String id = cursor.getString(0);
                        String name = cursor.getString(1);
                        String mime = cursor.getString(2);
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            if (depth < 6) {
                                ids.add(id);
                                depths.add(depth + 1);
                            }
                        } else if (isAudioFile(name, mime)) {
                            Uri uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id);
                            tracks.add(new AudioEngine.Track(uri, stripExtension(name)));
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 某些文档提供方会抛出安全或游标异常，返回已扫描到的部分结果。
        }
        Collections.sort(tracks, (left, right) -> left.name.compareToIgnoreCase(right.name));
        return tracks;
    }

    private boolean isAudioFile(String name, String mime) {
        if (mime != null && mime.startsWith("audio/")) {
            return true;
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String extension : AUDIO_EXTENSIONS) {
            if (lower.endsWith("." + extension)) {
                return true;
            }
        }
        return false;
    }

    private String stripExtension(String name) {
        if (name == null) {
            return "未命名";
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void restorePlaylist() {
        String json = preferences.getString(KEY_PLAYLIST, null);
        if (json == null) {
            return;
        }
        List<AudioEngine.Track> tracks = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String uri = item.optString("u", "");
                String name = item.optString("n", "未命名");
                if (uri.isEmpty()) {
                    continue;
                }
                tracks.add(new AudioEngine.Track(Uri.parse(uri), name));
            }
        } catch (JSONException ignored) {
            return;
        }
        if (!tracks.isEmpty()) {
            int savedIndex = preferences.getInt(KEY_INDEX, 0);
            audioEngine.setPlaylist(tracks, savedIndex, false);
            lastPersistedIndex = audioEngine.getCurrentIndex();
            lastPlaylistSignature = "";
            rebuildPlaylist();
        }
    }

    private void persistPlaylist() {
        List<AudioEngine.Track> tracks = audioEngine.getPlaylist();
        // 没有清空列表功能，空状态通常来自生命周期切换，不能覆盖已保存的数据。
        if (tracks.isEmpty()) {
            return;
        }
        JSONArray array = new JSONArray();
        for (AudioEngine.Track track : tracks) {
            JSONObject item = new JSONObject();
            try {
                item.put("u", track.uri.toString());
                item.put("n", track.name);
            } catch (JSONException ignored) {
                continue;
            }
            array.put(item);
        }
        // 退出时可能很快结束进程，同步提交确保列表已经写入磁盘。
        preferences.edit()
                .putString(KEY_PLAYLIST, array.toString())
                .putInt(KEY_INDEX, Math.max(0, audioEngine.getCurrentIndex()))
                .commit();
        lastPersistedIndex = audioEngine.getCurrentIndex();
    }

    @Override
    public void onSpectrum(float[] spectrum) {
        spectrumView.submitSpectrum(spectrum);
        if (previewView != null && controlsVisible) {
            previewView.submitSpectrum(spectrum);
        }
    }

    @Override
    public void onStateChanged() {
        runOnUiThread(this::updatePlaybackState);
    }

    @Override
    public void onError(String message) {
        runOnUiThread(() -> {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            showControls();
        });
    }

    private void updatePlaybackState() {
        if (spectrumView == null || !viewsReady) {
            return;
        }
        boolean micRunning = audioEngine.isMicRunning();
        boolean localPlaying = audioEngine.isLocalPlaying();
        boolean systemRunning = audioEngine.isSystemRunning();
        boolean hasLocal = audioEngine.hasLocal();
        boolean localReady = audioEngine.isLocalReady();
        boolean active = micRunning || localPlaying || systemRunning;

        spectrumView.setActive(active);
        if (active) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        if (micRunning) {
            playButton.setText("停止");
        } else if (systemRunning) {
            playButton.setText("停止");
        } else if (localPlaying) {
            playButton.setText("暂停");
        } else if (hasLocal && !localReady) {
            playButton.setText("载入中");
        } else if (hasLocal) {
            playButton.setText("播放");
        } else {
            playButton.setText("选择音乐");
        }
        playButton.setEnabled(micRunning || systemRunning || !hasLocal || localReady);
        previousButton.setEnabled(hasLocal);
        nextButton.setEnabled(hasLocal);
        styleSourceButton(microphoneButton, micRunning);
        styleSourceButton(musicButton, hasLocal && !audioEngine.getPlaylist().isEmpty() && !micRunning && !systemRunning);
        styleSourceButton(folderButton, false);
        styleSourceButton(systemButton, systemRunning);
        stylePrimaryButton(playButton);
        updateModeButton();

        if (micRunning) {
            preferences.edit().putString(KEY_SOURCE, "mic").apply();
        } else if (systemRunning) {
            preferences.edit().putString(KEY_SOURCE, "system").apply();
        } else if (localPlaying) {
            preferences.edit().putString(KEY_SOURCE, "local").apply();
        }
        if (audioEngine.getCurrentIndex() != lastPersistedIndex) {
            persistPlaylist();
        }
        rebuildPlaylistIfNeeded();
        updateProgress();
    }

    private void updateProgress() {
        if (progressSeek == null || progressLabel == null) {
            return;
        }
        int position = audioEngine.getCurrentPosition();
        int duration = audioEngine.getDuration();
        if (duration > 0) {
            progressSeek.setProgress((int) (position * 1000L / duration));
            progressLabel.setText(formatTime(position) + " / " + formatTime(duration));
        } else {
            progressSeek.setProgress(0);
            progressLabel.setText("00:00 / 00:00");
        }
        // 播放中每秒更新进度
        if (audioEngine.isLocalPlaying()) {
            controlsHandler.postDelayed(this::updateProgress, 1000);
        }
    }

    private static String formatTime(int milliseconds) {
        int seconds = milliseconds / 1000;
        return String.format("%02d:%02d", seconds / 60, seconds % 60);
    }

    private int playlistRows() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 3 : 6;
    }

    /** 样式区域高度 = 面板总高度 - 固定区域高度。 */
    private int styleAreaHeight() {
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int panelHeight = (int) (screenHeight * 0.92f);
        int fixedHeight = dp(10 + 32 + 46 + 48 + 10 + 40 + 8 + 34 + 6 + 42 * playlistRows());
        return Math.max(dp(150), panelHeight - fixedHeight);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateLayoutDirection();
    }

    /** 根据屏幕方向调整面板布局：竖屏上下分栏，横屏左右分栏。 */
    private void updateLayoutDirection() {
        if (controlPanel == null || playlistView == null || styleScroll == null) {
            return;
        }
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;

        // 面板高度
        ViewGroup.LayoutParams panelParams = controlPanel.getLayoutParams();
        panelParams.height = (int) (screenHeight * (landscape ? 0.96f : 0.92f));
        controlPanel.setLayoutParams(panelParams);

        // 播放列表行数
        ViewGroup.LayoutParams listParams = playlistView.getLayoutParams();
        listParams.height = dp(42) * playlistRows();
        playlistView.setLayoutParams(listParams);

        if (landscape) {
            // 横屏：左右分栏，预览区固定在右栏顶部
            controlPanel.setOrientation(LinearLayout.HORIZONTAL);
            // 将预览区移到 rightPanel 顶部
            if (previewView != null) {
                ViewGroup parent = (ViewGroup) previewView.getParent();
                if (parent != null) {
                    parent.removeView(previewView);
                }
                rightPanelRef.addView(previewView, 0, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(100)));
            }
            LinearLayout.LayoutParams fixedParams = (LinearLayout.LayoutParams) fixedAreaRef.getLayoutParams();
            fixedParams.width = screenWidth / 2 - dp(24);
            fixedParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
            fixedAreaRef.setLayoutParams(fixedParams);

            LinearLayout.LayoutParams rightParams = (LinearLayout.LayoutParams) rightPanelRef.getLayoutParams();
            rightParams.width = screenWidth / 2 - dp(24);
            rightParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
            rightPanelRef.setLayoutParams(rightParams);
        } else {
            // 竖屏：上下分栏，预览区固定在播放列表下方
            controlPanel.setOrientation(LinearLayout.VERTICAL);
            // 将预览区移到 fixedArea 底部（播放列表下方）
            if (previewView != null) {
                ViewGroup parent = (ViewGroup) previewView.getParent();
                if (parent != null) {
                    parent.removeView(previewView);
                }
                LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(100));
                previewParams.topMargin = dp(8);
                fixedAreaRef.addView(previewView, previewParams);
            }
            LinearLayout.LayoutParams fixedParams = (LinearLayout.LayoutParams) fixedAreaRef.getLayoutParams();
            fixedParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            fixedParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            fixedAreaRef.setLayoutParams(fixedParams);

            LinearLayout.LayoutParams rightParams = (LinearLayout.LayoutParams) rightPanelRef.getLayoutParams();
            rightParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
            rightParams.height = styleAreaHeight();
            rightPanelRef.setLayoutParams(rightParams);
        }
    }

    private void rebuildPlaylistIfNeeded() {
        if (playlistView == null) {
            return;
        }
        String signature = audioEngine.getPlaylist().size()
                + ":" + audioEngine.getCurrentIndex()
                + ":" + audioEngine.isLocalPlaying();
        if (signature.equals(lastPlaylistSignature)) {
            return;
        }
        lastPlaylistSignature = signature;
        rebuildPlaylist();
    }

    private void rebuildPlaylist() {
        if (playlistAdapter == null) {
            return;
        }
        playlistTitle.setText(getString(R.string.playlist_title, audioEngine.getPlaylist().size()));
        playlistAdapter.notifyDataSetChanged();
    }

    private void showControls() {
        controlsHandler.removeCallbacks(hideControlsAction);
        controlsVisible = true;
        rebuildPlaylistIfNeeded();
        if (previewView != null) {
            previewView.setActive(true);
        }
        controlPanel.animate().cancel();
        controlPanel.setVisibility(View.VISIBLE);
        controlPanel.setAlpha(0f);
        controlPanel.setTranslationY(dp(14));
        controlPanel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        scheduleControlsHide();
    }

    private void hideControls() {
        if (!controlsVisible) {
            return;
        }
        controlsVisible = false;
        controlsHandler.removeCallbacks(hideControlsAction);
        controlPanel.animate().cancel();
        controlPanel.animate()
                .alpha(0f)
                .translationY(dp(10))
                .setDuration(180L)
                .withEndAction(() -> controlPanel.setVisibility(View.GONE))
                .start();
    }

    private void hideControlsImmediately() {
        controlsVisible = false;
        controlsHandler.removeCallbacks(hideControlsAction);
        controlPanel.animate().cancel();
        controlPanel.setVisibility(View.GONE);
    }

    private void scheduleControlsHide() {
        if (!controlsVisible) {
            return;
        }
        controlsHandler.removeCallbacks(hideControlsAction);
        controlsHandler.postDelayed(hideControlsAction, CONTROL_TIMEOUT_MS);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (controlsVisible) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                controlsHandler.removeCallbacks(hideControlsAction);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                scheduleControlsHide();
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        if (controlsVisible) {
            hideControls();
        } else {
            finish();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterFullscreen();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (firstStart) {
            firstStart = false;
            return;
        }
        if (suppressResume || permissionFlowActive || !wasActiveBeforeStop) {
            return;
        }
        wasActiveBeforeStop = false;
        String source = preferences.getString(KEY_SOURCE, "mic");
        if ("local".equals(source) && audioEngine.hasLocal()) {
            requestPermissionThen(() -> audioEngine.playIndex(audioEngine.getCurrentIndex()));
        } else {
            requestPermissionThen(this::startMicrophone);
        }
    }

    private void enterFullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
    }

    @Override
    protected void onStop() {
        persistPlaylist();
        wasActiveBeforeStop = audioEngine.isMicRunning() || audioEngine.isLocalPlaying();
        audioEngine.stopAll();
        spectrumView.setActive(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideControlsImmediately();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        controlsHandler.removeCallbacksAndMessages(null);
        audioEngine.stopAll();
        super.onDestroy();
    }

    private TextView addSeekRow(LinearLayout panel, String label, SeekBar seekBar) {
        TextView text = textView(label, 14, 0xFFA9BAC8);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(30)
        );
        labelParams.topMargin = dp(6);
        panel.addView(text, labelParams);
        panel.addView(seekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(32)
        ));
        return text;
    }

    private TextView textView(String text, int sizeSp, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private Button controlButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(12);
        button.setTextColor(0xFFE8F2FA);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(6), 0, dp(6), 0);
        button.setStateListAnimator(null);
        return button;
    }

    private LinearLayout.LayoutParams weightedButtonParams(int startMargin, int endMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(36), 1f);
        params.leftMargin = startMargin;
        params.rightMargin = endMargin;
        return params;
    }

    private void styleSourceButton(Button button, boolean selected) {
        button.setBackground(rounded(selected ? 0xFF174552 : 0xFF19232E));
        button.setTextColor(selected ? 0xFF73EEFF : 0xFFD2DEE8);
    }

    private void stylePrimaryButton(Button button) {
        button.setBackground(rounded(button.isEnabled() ? 0xFF72E7F5 : 0xFF32454D));
        button.setTextColor(button.isEnabled() ? 0xFF031014 : 0xFF90A0A8);
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(12));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** 播放列表适配器：固定高度 ListView，超出部分滑动显示。 */
    private final class PlaylistAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            int size = audioEngine.getPlaylist().size();
            return size == 0 ? 1 : size;
        }

        @Override
        public Object getItem(int position) {
            List<AudioEngine.Track> list = audioEngine.getPlaylist();
            return list.isEmpty() ? null : list.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView row = convertView instanceof TextView ? (TextView) convertView : new TextView(MainActivity.this);
            row.setTextSize(13);
            row.setSingleLine(true);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), 0, dp(10), 0);
            row.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

            List<AudioEngine.Track> list = audioEngine.getPlaylist();
            if (list.isEmpty()) {
                row.setText(R.string.playlist_empty);
                row.setTextColor(0xFF77899A);
                row.setTextSize(12);
                row.setBackground(null);
                return row;
            }
            boolean selected = position == audioEngine.getCurrentIndex();
            AudioEngine.Track track = list.get(position);
            row.setText(getString(R.string.playlist_item, selected ? "▶  " : "", position + 1, track.name));
            row.setTextColor(selected ? 0xFF73EEFF : 0xFFC9D7E2);
            row.setBackground(selected ? rounded(0xFF142A38) : null);
            return row;
        }
    }

    private abstract class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
            controlsHandler.removeCallbacks(hideControlsAction);
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
            scheduleControlsHide();
        }
    }
}
