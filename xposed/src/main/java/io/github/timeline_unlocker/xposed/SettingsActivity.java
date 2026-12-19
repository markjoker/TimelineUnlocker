package io.github.timeline_unlocker.xposed;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.service.XposedService;

/**
 * 模块设置页。由 LSPosed / Vector 的「模块设置」入口打开。
 *
 * 设置保存在框架的 Remote Preferences 里（{@link XposedService#getRemotePreferences}），
 * hook 进程用 {@code XposedInterface#getRemotePreferences} 只读访问。
 * 框架服务未送达（模块未启用或框架不支持）时禁用控件并在状态卡片里提示。
 *
 * 签名区会加载已安装的地图代码，用和 hook 相同的逻辑检查签名是否匹配：
 * 内置签名已匹配且没填过签名时收起输入框。
 */
public class SettingsActivity extends AppCompatActivity implements ModuleApp.ServiceListener {
    private static final String TAG = "TimelineUnlocker";
    /** 输入停顿多久后再检查签名是否匹配地图。 */
    private static final long TYPING_CHECK_DELAY_MS = 300;

    private View coordinator;
    private MaterialCardView statusCard;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusSummary;
    private View forceEntryRow;
    private MaterialSwitch forceEntry;
    private TextInputLayout signaturesLayout;
    private TextInputEditText signatures;
    private Button save;
    private CircularProgressIndicator matchProgress;
    private ImageView matchIcon;
    private TextView matchText;
    private Button editButton;
    private View editor;

    private final ExecutorService checker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable typedCheck = this::checkTyped;
    /** 最近一次检查拿到的地图；null 表示还没检查完、未安装或加载失败。 */
    private MapsInspector.Snapshot maps;
    /** 用户点过「手动填写签名」后不再自动收起。 */
    private boolean editorExpanded;

    private SharedPreferences prefs;
    private boolean syncing;
    private boolean signaturesLoaded;
    /** 当前已保存的签名文本，用来判断输入框有没有未保存的修改。 */
    private String savedSignatures = ModuleSettings.DEFAULT_USER_SIGNATURES;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        coordinator = findViewById(R.id.coordinator);
        statusCard = findViewById(R.id.status_card);
        statusIcon = findViewById(R.id.status_icon);
        statusTitle = findViewById(R.id.status_title);
        statusSummary = findViewById(R.id.status_summary);
        forceEntryRow = findViewById(R.id.row_force_timeline_entry);
        forceEntry = findViewById(R.id.switch_force_timeline_entry);
        signaturesLayout = findViewById(R.id.layout_signatures);
        signatures = findViewById(R.id.edit_signatures);
        save = findViewById(R.id.button_save_signatures);
        matchProgress = findViewById(R.id.match_progress);
        matchIcon = findViewById(R.id.match_icon);
        matchText = findViewById(R.id.match_text);
        editButton = findViewById(R.id.button_edit_signatures);
        editor = findViewById(R.id.signature_editor);
        if (savedInstanceState != null) {
            editorExpanded = savedInstanceState.getBoolean(STATE_EDITOR_EXPANDED);
        }

        applyBottomInsets(findViewById(R.id.scroll));

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        findViewById(R.id.row_contact).setOnClickListener(
                v -> openLink(getString(R.string.settings_contact_url)));

        forceEntryRow.setOnClickListener(v -> forceEntry.toggle());
        forceEntry.setOnCheckedChangeListener((button, checked) -> {
            // bind() 同步已保存状态时不写入。
            if (prefs == null || syncing) return;
            prefs.edit().putBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY, checked).apply();
            showSavedSnackbar(getString(R.string.settings_restart_maps_hint));
        });

        signatures.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateSignatureState();
            }
        });
        save.setOnClickListener(v -> saveSignatures());
        editButton.setOnClickListener(v -> {
            editorExpanded = true;
            setEditorVisible(true);
            signatures.requestFocus();
        });

        bind(ModuleApp.setListener(this));
    }

    private static final String STATE_EDITOR_EXPANDED = "editor_expanded";

    @Override
    protected void onResume() {
        super.onResume();
        // 地图可能在离开页面期间更新过，回来时重新检查。
        checkSaved();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_EDITOR_EXPANDED, editorExpanded);
    }

    @Override
    protected void onDestroy() {
        ModuleApp.clearListener(this);
        main.removeCallbacks(typedCheck);
        checker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onServiceChanged(XposedService service) {
        runOnUiThread(() -> {
            if (!isDestroyed()) bind(service);
        });
    }

    private void bind(XposedService service) {
        prefs = openPrefs(service);
        boolean active = prefs != null;
        showStatus(service, active);
        setControlsEnabled(active);
        if (!active) {
            checkSaved();
            return;
        }

        syncing = true;
        forceEntry.setChecked(prefs.getBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY,
                ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY));
        forceEntry.jumpDrawablesToCurrentState();
        syncing = false;

        savedSignatures = prefs.getString(ModuleSettings.KEY_USER_SIGNATURES,
                ModuleSettings.DEFAULT_USER_SIGNATURES).trim();
        // 只在首次连上时填入已保存的值；之后（含屏幕旋转恢复的输入）保留用户正在编辑的内容。
        if (!signaturesLoaded) {
            signatures.setText(savedSignatures);
            signaturesLoaded = true;
        }
        updateSignatureState();
        checkSaved();
    }

    private void showStatus(XposedService service, boolean active) {
        int container;
        int onContainer;
        if (active) {
            container = getColor(R.color.status_success_container);
            onContainer = getColor(R.color.status_on_success_container);
            statusIcon.setImageResource(R.drawable.ic_status_active);
            statusTitle.setText(R.string.settings_status_active_title);
            statusSummary.setText(describeFramework(service));
        } else {
            container = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorErrorContainer);
            onContainer = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorOnErrorContainer);
            statusIcon.setImageResource(R.drawable.ic_status_failed);
            statusTitle.setText(R.string.settings_status_inactive_title);
            statusSummary.setText(R.string.settings_module_inactive);
        }
        statusCard.setCardBackgroundColor(container);
        statusIcon.setImageTintList(ColorStateList.valueOf(onContainer));
        statusTitle.setTextColor(onContainer);
        statusSummary.setTextColor(onContainer);
    }

    private String describeFramework(XposedService service) {
        try {
            return getString(R.string.settings_status_active_summary,
                    service.getFrameworkName(), service.getFrameworkVersion(), service.getApiVersion());
        } catch (RuntimeException e) {
            Log.w(TAG, "query framework info failed", e);
            return "";
        }
    }

    private void setControlsEnabled(boolean enabled) {
        forceEntryRow.setEnabled(enabled);
        forceEntry.setEnabled(enabled);
        findViewById(R.id.title_force_timeline_entry).setEnabled(enabled);
        findViewById(R.id.summary_force_timeline_entry).setEnabled(enabled);
        signaturesLayout.setEnabled(enabled);
        editButton.setEnabled(enabled);
        if (!enabled) save.setEnabled(false);
    }

    private String currentSignatures() {
        Editable e = signatures.getText();
        return e == null ? "" : e.toString().trim();
    }

    /** 输入时实时校验：显示识别到的条数或错误，只有改动且有效时才能保存。 */
    private void updateSignatureState() {
        String text = currentSignatures();
        boolean valid;
        if (text.isEmpty()) {
            valid = true;
            signaturesLayout.setError(null);
            signaturesLayout.setHelperText(getString(R.string.settings_signatures_helper_empty));
        } else {
            int n = SignatureTable.parse(text).size();
            valid = n > 0;
            if (valid) {
                signaturesLayout.setError(null);
                signaturesLayout.setHelperText(parsedText(n));
                // 停顿后再在后台检查这几条签名能不能匹配当前地图
                main.removeCallbacks(typedCheck);
                main.postDelayed(typedCheck, TYPING_CHECK_DELAY_MS);
            } else {
                signaturesLayout.setError(getString(R.string.settings_signatures_error));
            }
        }
        save.setEnabled(prefs != null && valid && !text.equals(savedSignatures));
    }

    private String parsedText(int n) {
        return getResources().getQuantityString(R.plurals.settings_signatures_helper_parsed, n, n);
    }

    /** 检查已保存的配置（hook 实际会用的签名），更新匹配状态行。 */
    private void checkSaved() {
        final String saved = prefs == null ? "" : savedSignatures;
        showMatchProgress();
        submit(() -> {
            MapsInspector.Snapshot snapshot;
            try {
                snapshot = MapsInspector.load(getApplicationContext());
            } catch (PackageManager.NameNotFoundException e) {
                post(() -> showMatchNoMaps());
                return;
            } catch (Throwable t) {
                Log.w(TAG, "load Google Maps failed", t);
                post(() -> showMatchFailed(t));
                return;
            }
            SignatureMatch match = SignatureMatch.evaluate(snapshot.lookup(), saved,
                    TimelineEntryTarget.builtInSignatures());
            post(() -> showMatch(snapshot, saved, match));
        });
    }

    /** 输入框里的签名（未保存）能否匹配当前地图，结果追加到输入框下方的提示里。 */
    private void checkTyped() {
        final MapsInspector.Snapshot snapshot = maps;
        final String text = currentSignatures();
        if (snapshot == null || text.isEmpty()) return;
        submit(() -> {
            SignatureMatch match = SignatureMatch.evaluate(snapshot.lookup(), text, new String[0][]);
            post(() -> {
                // 结果回来时用户又改了内容，就丢掉
                if (!text.equals(currentSignatures()) || match.userCount == 0) return;
                String parsed = parsedText(match.userCount);
                signaturesLayout.setHelperText(match.userMatch != null
                        ? getString(R.string.settings_signatures_helper_matches, parsed)
                        : getString(R.string.settings_signatures_helper_no_match, parsed));
            });
        });
    }

    private void showMatch(MapsInspector.Snapshot snapshot, String saved, SignatureMatch match) {
        maps = snapshot;
        String version = snapshot.shortVersion();
        boolean ok = match.effective() != null;
        String text;
        if (match.userMatch != null) {
            text = getString(R.string.settings_match_user_ok, match.userMatch, version);
        } else if (match.builtInMatch != null) {
            text = saved.isEmpty()
                    ? getString(R.string.settings_match_builtin_ok, match.builtInMatch, version)
                    : getString(R.string.settings_match_user_fallback, match.builtInMatch, version);
        } else {
            text = getString(R.string.settings_match_none, version);
        }
        boolean warn = ok && match.userMatch == null && !saved.isEmpty();
        if (!ok) {
            showMatchResult(R.drawable.ic_status_failed, errorColor(), text);
        } else if (warn) {
            showMatchResult(R.drawable.ic_status_inactive, getColor(R.color.status_warning), text);
        } else {
            showMatchResult(R.drawable.ic_status_active, getColor(R.color.status_success), text);
        }
        // 内置签名能用、也没填过签名：不需要改，收起输入框
        boolean collapse = match.builtInMatch != null && saved.isEmpty()
                && currentSignatures().isEmpty() && !editorExpanded;
        setEditorVisible(!collapse);
        checkTyped();
    }

    private void showMatchProgress() {
        matchProgress.setVisibility(View.VISIBLE);
        matchIcon.setVisibility(View.GONE);
        matchText.setTextColor(MaterialColors.getColor(matchText,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        matchText.setText(R.string.settings_match_checking);
    }

    private void showMatchNoMaps() {
        maps = null;
        showMatchResult(R.drawable.ic_status_inactive,
                MaterialColors.getColor(matchIcon, com.google.android.material.R.attr.colorOnSurfaceVariant),
                getString(R.string.settings_match_no_maps));
        setEditorVisible(true);
    }

    private void showMatchFailed(Throwable t) {
        maps = null;
        String reason = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
        showMatchResult(R.drawable.ic_status_failed, errorColor(),
                getString(R.string.settings_match_failed, reason));
        setEditorVisible(true);
    }

    private void showMatchResult(int icon, int color, String text) {
        matchProgress.setVisibility(View.GONE);
        matchIcon.setVisibility(View.VISIBLE);
        matchIcon.setImageResource(icon);
        matchIcon.setImageTintList(ColorStateList.valueOf(color));
        matchText.setTextColor(MaterialColors.getColor(matchText,
                com.google.android.material.R.attr.colorOnSurface));
        matchText.setText(text);
    }

    private int errorColor() {
        return MaterialColors.getColor(matchIcon, androidx.appcompat.R.attr.colorError);
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Snackbar.make(coordinator, R.string.settings_link_failed, Snackbar.LENGTH_SHORT).show();
        }
    }

    private void setEditorVisible(boolean visible) {
        editor.setVisibility(visible ? View.VISIBLE : View.GONE);
        editButton.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void submit(Runnable task) {
        if (checker.isShutdown()) return;
        try {
            checker.execute(task);
        } catch (RuntimeException e) {
            Log.w(TAG, "schedule check failed", e);
        }
    }

    private void post(Runnable uiTask) {
        runOnUiThread(() -> {
            if (!isDestroyed()) uiTask.run();
        });
    }

    private void saveSignatures() {
        if (prefs == null) return;
        String text = currentSignatures();
        prefs.edit().putString(ModuleSettings.KEY_USER_SIGNATURES, text).apply();
        savedSignatures = text;
        updateSignatureState();
        signatures.clearFocus();
        checkSaved();
        if (text.isEmpty()) {
            showSavedSnackbar(getString(R.string.settings_signatures_cleared));
        } else {
            int n = SignatureTable.parse(text).size();
            showSavedSnackbar(getResources().getQuantityString(R.plurals.settings_signatures_saved, n, n));
        }
    }

    /** 保存提示，附带「应用信息」入口，方便直接强行停止地图。 */
    private void showSavedSnackbar(String message) {
        Snackbar.make(coordinator, message, Snackbar.LENGTH_LONG)
                .setAction(R.string.settings_action_maps_info, v -> openMapsAppInfo())
                .show();
    }

    private void openMapsAppInfo() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", MapsInspector.MAPS_PACKAGE, null));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "open Maps app info failed", e);
        }
    }

    /** 边到边显示：内容可滚到导航栏下方，最后一项和输入法弹出时不被遮挡。 */
    private static void applyBottomInsets(View scroll) {
        final int base = scroll.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, v.getPaddingTop(), bars.right,
                    base + Math.max(bars.bottom, ime.bottom));
            return insets;
        });
    }

    private static SharedPreferences openPrefs(XposedService service) {
        if (service == null) return null;
        try {
            return service.getRemotePreferences(ModuleSettings.PREFS_NAME);
        } catch (RuntimeException e) {
            Log.w(TAG, "open remote preferences failed", e);
            return null;
        }
    }
}
