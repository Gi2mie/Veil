package net.torroutes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

final class ExitCountryPicker {
    private ExitCountryPicker() {}

    static String label(Context context, String code) {
        return code == null ? context.getString(R.string.auto) : new Locale("", code).getDisplayCountry(AppLanguage.locale(context));
    }

    private static final class Option {
        final String code;
        final String text;

        Option(Context context, String code) {
            this.code = code;
            text = code == null ? label(context, null) : label(context, code) + " · " + code;
        }
    }

    static void show(Activity owner, Rules rules, String key, boolean app, String title, Runnable onChanged) {
        String selected = rules.exitCountry(key, app);
        Locale locale = AppLanguage.locale(owner);
        List<Option> options = new ArrayList<>();
        for (String code : Locale.getISOCountries()) options.add(new Option(owner, code));
        options.sort(Comparator.comparing(option -> option.text, Collator.getInstance(locale)));
        options.add(0, new Option(owner, null));

        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        float density = owner.getResources().getDisplayMetrics().density;
        int edge = Math.round(24 * density);
        body.setPadding(edge, 0, edge, 0);

        TextView info = new TextView(owner);
        info.setText(title + "\n" + owner.getString(R.string.country_picker_help) + " "
                + owner.getString(app ? R.string.country_app_help : R.string.country_site_help));
        body.addView(info, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        EditText search = new EditText(owner);
        search.setSingleLine(true);
        search.setHint(owner.getString(R.string.country_search));
        body.addView(search, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ListView list = new ListView(owner);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        int height = owner.getResources().getDisplayMetrics().heightPixels;
        body.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.min(height / 2, Math.round(320 * density))));

        List<Option> visible = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(owner, android.R.layout.simple_list_item_single_choice);
        list.setAdapter(adapter);
        Runnable filter = () -> {
            String query = search.getText().toString().trim().toLowerCase(locale);
            visible.clear();
            adapter.setNotifyOnChange(false);
            adapter.clear();
            int checked = -1;
            for (Option option : options) {
                if (!option.text.toLowerCase(locale).contains(query)) continue;
                if (Objects.equals(option.code, selected)) checked = visible.size();
                visible.add(option);
                adapter.add(option.text);
            }
            list.clearChoices();
            adapter.notifyDataSetChanged();
            if (checked >= 0) list.setItemChecked(checked, true);
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        filter.run();

        AlertDialog dialog = new AlertDialog.Builder(owner).setTitle(owner.getString(R.string.exit_country))
                .setView(body).setNegativeButton(owner.getString(R.string.cancel), null).create();
        list.setOnItemClickListener((parent, row, position, id) -> {
            if (Traffic.running) {
                Toast.makeText(owner, owner.getString(R.string.rules_locked), Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                rules.setExitCountry(key, app, visible.get(position).code);
                dialog.dismiss();
                onChanged.run();
            } catch (IllegalArgumentException e) {
                Toast.makeText(owner, UiMessages.display(owner, e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }
}
