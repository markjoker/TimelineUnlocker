package io.github.timeline_unlocker.xposed;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 模块设置页。由 LSPosed / Vector 的「模块设置」入口打开。
 *
 * 偏好以 MODE_WORLD_READABLE 打开：LSPosed（xposedminversion >= 93）会把它重定向到
 * hook 进程可读的位置，供 {@link de.robv.android.xposed.XSharedPreferences} 读取。
 * 模块未在框架中启用时该模式会抛 SecurityException，此时禁用开关并提示。
 */
public class SettingsActivity extends Activity {

    @Override
    @SuppressWarnings("deprecation") // getSystemWindowInset*：minSdk 26 需要兼容
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        View root = findViewById(R.id.root);
        final int basePadding = root.getPaddingTop();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            v.setPadding(v.getPaddingLeft(), basePadding + top, v.getPaddingRight(), basePadding + bottom);
            return insets;
        });

        Switch forceEntry = findViewById(R.id.switch_force_timeline_entry);
        TextView status = findViewById(R.id.status);

        final SharedPreferences prefs = openModulePrefs();
        if (prefs == null) {
            forceEntry.setEnabled(false);
            status.setText(R.string.settings_module_inactive);
            status.setVisibility(View.VISIBLE);
            return;
        }

        forceEntry.setChecked(prefs.getBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY,
                ModuleSettings.DEFAULT_FORCE_TIMELINE_ENTRY));
        forceEntry.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean(ModuleSettings.KEY_FORCE_TIMELINE_ENTRY, checked).apply();
            status.setText(R.string.settings_restart_maps_hint);
            status.setVisibility(View.VISIBLE);
        });

        EditText signatures = findViewById(R.id.edit_signatures);
        Button save = findViewById(R.id.button_save_signatures);
        signatures.setText(prefs.getString(ModuleSettings.KEY_USER_SIGNATURES,
                ModuleSettings.DEFAULT_USER_SIGNATURES));
        save.setOnClickListener(v -> {
            String text = signatures.getText().toString().trim();
            prefs.edit().putString(ModuleSettings.KEY_USER_SIGNATURES, text).apply();
            int n = SignatureTable.parse(text).size();
            if (text.isEmpty()) {
                status.setText(R.string.settings_signatures_cleared);
            } else {
                status.setText(getString(R.string.settings_signatures_saved, n));
            }
            status.setVisibility(View.VISIBLE);
        });
    }

    @SuppressLint("WorldReadableFiles")
    @SuppressWarnings("deprecation")
    private SharedPreferences openModulePrefs() {
        try {
            return getSharedPreferences(ModuleSettings.PREFS_NAME, Context.MODE_WORLD_READABLE);
        } catch (SecurityException e) {
            return null;
        }
    }
}
