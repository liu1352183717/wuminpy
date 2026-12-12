package com.wumin.ui2;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.*;
import android.os.*;
import android.text.*;
import android.util.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.webkit.*;
import android.widget.*;

import androidx.recyclerview.widget.RecyclerView;

import com.wumin.python.bridge.R;
import com.wumin.ui2.PythonUI2Renderer.StringListAdapter;

import org.json.*;

import java.io.*;
import java.util.*;

/** UI2 类型专属的属性应用与事件绑定；渲染器只保留通用逻辑。 */
final class PythonUI2TypeBehavior {
    private PythonUI2TypeBehavior() {}

    static void bindAndClick(PythonUI2Renderer renderer, View view, String type,
                            String key, boolean created, JSONObject props) throws JSONException {
        if (created) {
            if ("switch".equals(type)) {
                ((Switch) view).setOnCheckedChangeListener((button, value) ->
                        renderer.dispatch(key, "change", Boolean.toString(value)));
            }
            if ("checkbox".equals(type)) {
                ((CheckBox) view).setOnCheckedChangeListener((button, value) -> {
                    if (!Boolean.TRUE.equals(button.getTag(R.id.python_ui2_suppress_text))) {
                        renderer.dispatch(key, "change", Boolean.toString(value));
                    }
                });
            }
            if ("radio_group".equals(type)) {
                ((RadioGroup) view).setOnCheckedChangeListener((group, checkedId) -> {
                    if (checkedId == -1
                            || Boolean.TRUE.equals(group.getTag(R.id.python_ui2_radio_suppress))) return;
                    View selected = group.findViewById(checkedId);
                    Object option = selected == null ? null : selected.getTag(R.id.python_ui2_radio_option);
                    if (option instanceof String) renderer.dispatch(key, "change", (String) option);
                });
            }
            if ("slider".equals(type)) {
                ((SeekBar) view).setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (fromUser
                                && !Boolean.TRUE.equals(seekBar.getTag(R.id.python_ui2_suppress_text))) {
                            Object minimum = seekBar.getTag(R.id.python_ui2_slider_min);
                            int min = minimum instanceof Number ? ((Number) minimum).intValue() : 0;
                            renderer.dispatch(key, "change", Integer.toString(min + progress));
                        }
                    }

                    @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {}
                });
            }
            if ("rating_bar".equals(type)) {
                ((RatingBar) view).setOnRatingBarChangeListener((ratingBar, rating, fromUser) -> {
                    if (fromUser
                            && !Boolean.TRUE.equals(ratingBar.getTag(R.id.python_ui2_rating_suppress))) {
                        renderer.dispatch(key, "change", Float.toString(rating));
                    }
                });
            }
            if ("number_picker".equals(type)) {
                ((NumberPicker) view).setOnValueChangedListener((picker, oldValue, newValue) -> {
                    if (!Boolean.TRUE.equals(picker.getTag(R.id.python_ui2_number_suppress))) {
                        renderer.dispatch(key, "change", Integer.toString(newValue));
                    }
                });
            }
            if ("dropdown".equals(type)) {
                ((Spinner) view).setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent, View selected,
                                               int position, long id) {
                        Object item = parent.getItemAtPosition(position);
                        if (item == null) return;
                        String value = item.toString();
                        if (Boolean.TRUE.equals(parent.getTag(R.id.python_ui2_spinner_suppress))) {
                            parent.setTag(R.id.python_ui2_spinner_suppress, null);
                            return;
                        }
                        Object renderedValue = parent.getTag(R.id.python_ui2_spinner_value);
                        if (renderedValue instanceof String && renderedValue.equals(value)) return;
                        parent.setTag(R.id.python_ui2_spinner_value, value);
                        renderer.dispatch(key, "change", value);
                    }

                    @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                });
            }
            if ("lazy_list".equals(type)) {
                ((StringListAdapter) ((RecyclerView) view).getAdapter()).setOnSelect(
                        value -> renderer.dispatch(key, "select", value));
            }
            if ("custom".equals(type)) {
                PythonUI2Control control = renderer.requireControl(props);
                control.bindEvents(view, (event, value) -> renderer.dispatch(key, event, value));
            }
        }
        if ("button".equals(type) || "icon_button".equals(type)
                || "popup_menu".equals(type) || "date_picker".equals(type)
                || "time_picker".equals(type) || "alert_dialog".equals(type)) {
            JSONObject clickProps = props;
            view.setOnClickListener(clicked ->
                    handleClick(renderer, key, type, clickProps, clicked));
        }
    }

    static void applyCustomUpdate(PythonUI2Renderer renderer, View view, String type,
                                  JSONObject props, JSONObject oldProps) throws JSONException {
        if ("custom".equals(type)) {
            renderer.requireControl(props).update(view, props, oldProps == null
                    ? new JSONObject() : oldProps);
        }
    }

    static void apply(PythonUI2Renderer renderer, View view, String type, String key,
                      JSONObject props, JSONObject oldProps) throws JSONException {
        if ("column".equals(type) || "row".equals(type) || "card".equals(type)) {
            int orientation = "row".equals(type)
                    || ("card".equals(type)
                    && "horizontal".equals(props.optString("orientation", "vertical")))
                    ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
            if (((LinearLayout) view).getOrientation() != orientation) {
                ((LinearLayout) view).setOrientation(orientation);
            }
        } else if ("text".equals(type) || "button".equals(type)
                || "popup_menu".equals(type)
                || "input".equals(type) || "checkbox".equals(type)
                || "radio_button".equals(type) || "date_picker".equals(type)
                || "time_picker".equals(type) || "alert_dialog".equals(type)) {
            TextView textView = (TextView) view;
            String text = props.optString("text", "");
            if ("date_picker".equals(type) || "time_picker".equals(type)) {
                String value = stringValue(props, "value", "");
                if (!value.isEmpty()) text = value;
            }
            if (!text.equals(textView.getText().toString())) {
                if (view instanceof EditText) view.setTag(R.id.python_ui2_suppress_text, Boolean.TRUE);
                textView.setText(text);
                if (view instanceof EditText) view.setTag(R.id.python_ui2_suppress_text, null);
            }
            if (renderer.changed(oldProps, props, "size") && props.has("size")) {
                textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, (float) props.optDouble("size", 16));
            }
            if (renderer.changed(oldProps, props, "color") && props.has("color")) {
                try {
                    textView.setTextColor(Color.parseColor(props.getString("color")));
                } catch (IllegalArgumentException ignored) {
                    textView.setTextColor(Color.BLACK);
                }
            }
            if (renderer.changed(oldProps, props, "bold") || renderer.changed(oldProps, props, "italic")
                    || renderer.changed(oldProps, props, "font_family")) {
                boolean bold = props.optBoolean("bold", false);
int style = bold && props.optBoolean("italic", false) ? Typeface.BOLD_ITALIC : (bold ? Typeface.BOLD : (props.optBoolean("italic", false) ? Typeface.ITALIC : Typeface.NORMAL));
                textView.setTypeface(Typeface.create(
                        props.optString("font_family", "sans"), style));
            }
            if (renderer.changed(oldProps, props, "gravity")) {
                textView.setGravity(textGravity(props.optString("gravity", "start")));
            }
            if (renderer.changed(oldProps, props, "max_lines")) {
                if (props.has("max_lines") && !props.isNull("max_lines")) {
                    textView.setMaxLines(Math.max(1, props.optInt("max_lines", Integer.MAX_VALUE)));
                } else {
                    textView.setMaxLines(Integer.MAX_VALUE);
                }
            }
            if ("text".equals(type) && renderer.changed(oldProps, props, "selectable")) {
                textView.setTextIsSelectable(props.optBoolean("selectable", false));
            }
            if (view instanceof EditText && renderer.changed(oldProps, props, "hint")) {
                ((EditText) view).setHint(props.optString("hint", ""));
            }
            if (view instanceof EditText) applyInputOptions(renderer, (EditText) view, props, oldProps);
        }
        if ("checkbox".equals(type)) {
            CheckBox checkbox = (CheckBox) view;
            boolean checked = props.optBoolean("checked", false);
            if (checkbox.isChecked() != checked) {
                checkbox.setTag(R.id.python_ui2_suppress_text, Boolean.TRUE);
                checkbox.setChecked(checked);
                checkbox.setTag(R.id.python_ui2_suppress_text, null);
            }
        } else if ("switch".equals(type)) {
            Switch button = (Switch) view;
            boolean checked = props.optBoolean("checked", false);
            if (button.isChecked() != checked) {
                button.setOnCheckedChangeListener(null);
                button.setChecked(checked);
                button.setOnCheckedChangeListener((CompoundButton ignored, boolean value) ->
                    renderer.dispatch(key, "change", Boolean.toString(value)));
            }
        } else if ("slider".equals(type)) {
            SeekBar slider = (SeekBar) view;
            int min = props.optInt("min", 0);
            int max = Math.max(min, props.optInt("max", 100));
            long range = (long) max - min;
            int seekMax = (int) Math.min(Integer.MAX_VALUE, range);
            int value = props.optInt("value", min);
            int progress = (int) Math.max(0L, Math.min((long) seekMax, (long) value - min));
            slider.setTag(R.id.python_ui2_slider_min, min);
            slider.setTag(R.id.python_ui2_suppress_text, Boolean.TRUE);
            if (slider.getMax() != seekMax) slider.setMax(seekMax);
            if (slider.getProgress() != progress) slider.setProgress(progress);
            slider.setTag(R.id.python_ui2_suppress_text, null);
        } else if ("dropdown".equals(type)) {
            applyDropdown(renderer, (Spinner) view, props);
        } else if ("rating_bar".equals(type)) {
            RatingBar rating = (RatingBar) view;
            int stars = Math.max(1, props.optInt("max", 5));
            float step = (float) Math.max(0.1, props.optDouble("step", 0.5));
            if (rating.getNumStars() != stars) rating.setNumStars(stars);
            if (Float.compare(rating.getStepSize(), step) != 0) rating.setStepSize(step);
            rating.setIsIndicator(props.optBoolean("indicator", false));
            float value = (float) Math.max(0, Math.min(stars, props.optDouble("value", 0)));
            if (Float.compare(rating.getRating(), value) != 0) {
                rating.setTag(R.id.python_ui2_rating_suppress, Boolean.TRUE);
                rating.setRating(value);
                rating.setTag(R.id.python_ui2_rating_suppress, null);
            }
        } else if ("number_picker".equals(type)) {
            NumberPicker picker = (NumberPicker) view;
            int min = props.optInt("min", 0);
            int max = Math.max(min, props.optInt("max", 100));
            int value = Math.max(min, Math.min(max, props.optInt("value", min)));
            picker.setTag(R.id.python_ui2_number_suppress, Boolean.TRUE);
            picker.setMinValue(min);
            picker.setMaxValue(max);
            if (picker.getValue() != value) picker.setValue(value);
            picker.setTag(R.id.python_ui2_number_suppress, null);
        } else if ("lazy_list".equals(type)) {
            JSONArray items = props.optJSONArray("items");
            int rowHeight = Math.max(1, props.optInt("row_height", 48));
            ((StringListAdapter) ((RecyclerView) view).getAdapter())
                    .setItems(items, renderer.dp(rowHeight));
        } else if ("image".equals(type) || "icon_button".equals(type)) {
            applyImage(renderer, (ImageView) view, props, oldProps);
        } else if ("web_view".equals(type)) {
            applyWebView(renderer, (WebView) view, props, oldProps);
        } else if ("spacer".equals(type)) {
            view.setBackgroundColor(Color.TRANSPARENT);
        } else if ("progress".equals(type)) {
            ProgressBar progressBar = (ProgressBar) view;
            int max = Math.max(1, props.optInt("max", 100));
            int value = Math.max(0, Math.min(max, props.optInt("value", 0)));
            progressBar.setIndeterminate(props.optBoolean("indeterminate", false));
            if (progressBar.getMax() != max) progressBar.setMax(max);
            if (progressBar.getProgress() != value) progressBar.setProgress(value);
        }
        if ("grid".equals(type)) {
            ((GridLayout) view).setColumnCount(Math.max(1, props.optInt("columns", 2)));
        } else if ("radio_group".equals(type)) {
            ((RadioGroup) view).setOrientation("horizontal".equals(props.optString("orientation"))
                    ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        } else if ("radio_button".equals(type)) {
            view.setTag(R.id.python_ui2_radio_option, props.optString("option", ""));
        }
        if (view instanceof EditText) {
            EditText edit = (EditText) view;
            Object marker = edit.getTag(R.id.python_ui2_watcher);
            if (marker == null) {
                edit.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                        if (!Boolean.TRUE.equals(edit.getTag(R.id.python_ui2_suppress_text))) {
                            renderer.dispatch(key, "change", s.toString());
                        }
                    }
                    @Override public void afterTextChanged(Editable s) {}
                });
                edit.setTag(R.id.python_ui2_watcher, Boolean.TRUE);
            }
        }
        int width = renderer.dimension(props, "width", ViewGroup.LayoutParams.MATCH_PARENT);
        int height = renderer.dimension(props, "height", ViewGroup.LayoutParams.WRAP_CONTENT);
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null || params.width != width || params.height != height) {
            if (params == null) params = new ViewGroup.LayoutParams(width, height);
            params.width = width;
            params.height = height;
            if (view.getParent() instanceof ViewGroup) view.setLayoutParams(params);
        }
        if (renderer.changed(oldProps, props, "padding")) {
            int padding = renderer.dp((float) props.optDouble("padding", 0));
            view.setPadding(padding, padding, padding, padding);
        }
        if (renderer.changed(oldProps, props, "alpha")) {
            view.setAlpha((float) Math.max(0, Math.min(1, props.optDouble("alpha", 1))));
        }
        if (renderer.changed(oldProps, props, "enabled")) {
            view.setEnabled(props.optBoolean("enabled", true));
        }
        if (renderer.changed(oldProps, props, "elevation")) {
            view.setElevation(renderer.dp((float) Math.max(0, props.optDouble("elevation", 0))));
        }
        if (renderer.changed(oldProps, props, "rotation")) {
            view.setRotation((float) props.optDouble("rotation", 0));
        }
    }

    static void applyDropdown(PythonUI2Renderer renderer, Spinner spinner, JSONObject props) throws JSONException {
        JSONArray jsonOptions = props.optJSONArray("options");
        ArrayList<String> options = new ArrayList<>();
        if (jsonOptions != null) {
            for (int i = 0; i < jsonOptions.length(); i++) {
                options.add(jsonOptions.optString(i, ""));
            }
        }
        String requested = stringValue(props, "value",
                options.isEmpty() ? "" : options.get(0));
        int selected = options.indexOf(requested);
        if (selected < 0 && !options.isEmpty()) selected = 0;
        String value = options.isEmpty() ? "" : options.get(selected);
        Object previous = spinner.getTag(R.id.python_ui2_list_items);
        boolean updateAdapter = !(previous instanceof List) || !previous.equals(options);
        boolean updateSelection = !options.isEmpty()
                && spinner.getSelectedItemPosition() != selected;
        if (updateAdapter || updateSelection) {
            spinner.setTag(R.id.python_ui2_spinner_suppress, Boolean.TRUE);
        }
        spinner.setTag(R.id.python_ui2_spinner_value, value);
        if (updateAdapter) {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(
                    renderer.context, android.R.layout.simple_spinner_item, options);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setAdapter(adapter);
            spinner.setTag(R.id.python_ui2_list_items, new ArrayList<>(options));
        }
        if (options.isEmpty()) return;
        if (spinner.getSelectedItemPosition() != selected) spinner.setSelection(selected);
    }

    static void applyImage(PythonUI2Renderer renderer, ImageView image, JSONObject props, JSONObject oldProps) {
        if (renderer.changed(oldProps, props, "scale_type")) {
            image.setScaleType(imageScaleType(props.optString("scale_type", "fit_center")));
        }
        if (renderer.changed(oldProps, props, "source")) {
            String source = props.optString("source", "");
            if (source.isEmpty()) {
                image.setImageDrawable(null);
            } else if (source.startsWith("@android:drawable/")) {
                int resource = renderer.context.getResources().getIdentifier(
                        source.substring("@android:drawable/".length()), "drawable", "android");
                if (resource == 0) image.setImageDrawable(null);
                else image.setImageResource(resource);
            } else if (source.startsWith("@drawable/")) {
                int resource = renderer.context.getResources().getIdentifier(
                        source.substring("@drawable/".length()), "drawable", renderer.context.getPackageName());
                if (resource == 0) image.setImageDrawable(null);
                else image.setImageResource(resource);
            } else {
                Uri uri = source.contains(":") ? Uri.parse(source) : Uri.fromFile(new File(source));
                image.setImageURI(uri);
            }
        }
    }

    static void applyWebView(PythonUI2Renderer renderer, WebView webView, JSONObject props, JSONObject oldProps) {
        WebSettings settings = webView.getSettings();
        if (renderer.changed(oldProps, props, "java_script")) {
            settings.setJavaScriptEnabled(props.optBoolean("java_script", false));
        }
        if (renderer.changed(oldProps, props, "dom_storage")) {
            settings.setDomStorageEnabled(props.optBoolean("dom_storage", false));
        }
        if (renderer.changed(oldProps, props, "allow_file_access")) {
            settings.setAllowFileAccess(props.optBoolean("allow_file_access", false));
        }
        if (renderer.changed(oldProps, props, "source")
                || renderer.changed(oldProps, props, "source_type")) {
            String source = props.optString("source", "");
            if ("html".equals(props.optString("source_type", "url"))) {
                webView.loadDataWithBaseURL(
                        null, source, "text/html", "UTF-8", null);
            } else {
                webView.loadUrl(source);
            }
        }
    }

    static void applyInputOptions(PythonUI2Renderer renderer, EditText edit, JSONObject props, JSONObject oldProps) {
        if (renderer.changed(oldProps, props, "input_type") || renderer.changed(oldProps, props, "multiline")) {
            String type = props.optString("input_type", "text");
            boolean multiline = props.optBoolean("multiline", false);
            int inputType;
            switch (type) {
                case "number": inputType = InputType.TYPE_CLASS_NUMBER; break;
                case "decimal":
                    inputType = InputType.TYPE_CLASS_NUMBER
                            | InputType.TYPE_NUMBER_FLAG_DECIMAL
                            | InputType.TYPE_NUMBER_FLAG_SIGNED;
                    break;
                case "phone": inputType = InputType.TYPE_CLASS_PHONE; break;
                case "email":
                    inputType = InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
                    break;
                case "password":
                    inputType = InputType.TYPE_CLASS_TEXT
                            | InputType.TYPE_TEXT_VARIATION_PASSWORD;
                    break;
                case "number_password":
                    inputType = InputType.TYPE_CLASS_NUMBER
                            | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
                    break;
                default: inputType = InputType.TYPE_CLASS_TEXT;
            }
            if (multiline && "text".equals(type)) inputType |= InputType.TYPE_TEXT_FLAG_MULTI_LINE;
            edit.setInputType(inputType);
            edit.setSingleLine(!multiline);
        }
        if (renderer.changed(oldProps, props, "max_length")) {
            if (props.has("max_length") && !props.isNull("max_length")) {
                edit.setFilters(new InputFilter[]{
                        new InputFilter.LengthFilter(Math.max(0, props.optInt("max_length", 0)))
                });
            } else {
                edit.setFilters(new InputFilter[0]);
            }
        }
        if (renderer.changed(oldProps, props, "ime_action")) {
            int action;
            switch (props.optString("ime_action", "done")) {
                case "go": action = EditorInfo.IME_ACTION_GO; break;
                case "next": action = EditorInfo.IME_ACTION_NEXT; break;
                case "search": action = EditorInfo.IME_ACTION_SEARCH; break;
                case "send": action = EditorInfo.IME_ACTION_SEND; break;
                case "none": action = EditorInfo.IME_ACTION_NONE; break;
                default: action = EditorInfo.IME_ACTION_DONE;
            }
            edit.setImeOptions(action);
        }
    }

    static void handleClick(PythonUI2Renderer renderer, String key, String type, JSONObject props, View clicked) {
        if ("button".equals(type)) {
            renderer.dispatch(key, "click", "");
        } else if ("icon_button".equals(type)) {
            renderer.dispatch(key, "click", "");
        } else if ("popup_menu".equals(type)) {
            PopupMenu menu = new PopupMenu(renderer.context, clicked);
            JSONArray items = props.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    menu.getMenu().add(items.optString(i, ""));
                }
            }
            menu.setOnMenuItemClickListener(item -> {
                renderer.dispatch(key, "select", item.getTitle().toString());
                return true;
            });
            menu.show();
        } else if ("date_picker".equals(type)) {
            Calendar calendar = parseCalendar(stringValue(props, "value", ""), false);
            DatePickerDialog dialog = new DatePickerDialog(renderer.context,
                    (DatePicker picker, int year, int month, int day) -> {
                        String value = String.format(Locale.US, "%04d-%02d-%02d",
                                year, month + 1, day);
                        ((Button) clicked).setText(value);
                        renderer.dispatch(key, "change", value);
                    }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                    calendar.get(Calendar.DAY_OF_MONTH));
            dialog.show();
        } else if ("time_picker".equals(type)) {
            Calendar calendar = parseCalendar(stringValue(props, "value", ""), true);
            TimePickerDialog dialog = new TimePickerDialog(renderer.context,
                    (TimePicker picker, int hour, int minute) -> {
                        String value = String.format(Locale.US, "%02d:%02d", hour, minute);
                        ((Button) clicked).setText(value);
                        renderer.dispatch(key, "change", value);
                    }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE),
                    props.optBoolean("is_24_hour", true));
            dialog.show();
        } else {
            AlertDialog.Builder builder = new AlertDialog.Builder(renderer.context)
                    .setTitle(props.optString("title", ""))
                    .setMessage(props.optString("message", ""))
                    .setPositiveButton(props.optString("positive", "OK"),
                            (dialog, which) -> renderer.dispatch(key, "confirm", "true"));
            if (props.has("negative") && !props.isNull("negative")) {
                builder.setNegativeButton(props.optString("negative", "Cancel"),
                        (dialog, which) -> renderer.dispatch(key, "cancel", "false"));
            }
            builder.setOnCancelListener(dialog -> renderer.dispatch(key, "cancel", "false")).show();
        }
    }

    static Calendar parseCalendar(String value, boolean time) {
        Calendar calendar = Calendar.getInstance();
        try {
            if (time) {
                String[] parts = value.split(":");
                if (parts.length == 2) {
                    calendar.set(Calendar.HOUR_OF_DAY, Integer.parseInt(parts[0]));
                    calendar.set(Calendar.MINUTE, Integer.parseInt(parts[1]));
                }
            } else {
                String[] parts = value.split("-");
                if (parts.length == 3) {
                    calendar.set(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) - 1,
                            Integer.parseInt(parts[2]));
                }
            }
        } catch (NumberFormatException ignored) {
            return Calendar.getInstance();
        }
        return calendar;
    }

    static String stringValue(JSONObject props, String name, String fallback) {
        Object value = props.opt(name);
        return value == null || value == JSONObject.NULL ? fallback : value.toString();
    }

    static int textGravity(String value) {
        switch (value) {
            case "center": return Gravity.CENTER;
            case "end": return Gravity.END | Gravity.CENTER_VERTICAL;
            case "center_vertical": return Gravity.CENTER_VERTICAL;
            case "bottom": return Gravity.BOTTOM;
            case "top": return Gravity.TOP;
            default: return Gravity.START | Gravity.CENTER_VERTICAL;
        }
    }

    static int layoutGravity(String value) {
        switch (value) {
            case "center": return Gravity.CENTER;
            case "center_horizontal": return Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            case "center_vertical": return Gravity.CENTER_VERTICAL | Gravity.START;
            case "top_end": return Gravity.TOP | Gravity.END;
            case "bottom_start": return Gravity.BOTTOM | Gravity.START;
            case "bottom_end": return Gravity.BOTTOM | Gravity.END;
            case "bottom_center": return Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            case "top_start":
            default: return Gravity.TOP | Gravity.START;
        }
    }

    static ImageView.ScaleType imageScaleType(String value) {
        switch (value) {
            case "center_crop": return ImageView.ScaleType.CENTER_CROP;
            case "center": return ImageView.ScaleType.CENTER;
            case "fit_start": return ImageView.ScaleType.FIT_START;
            case "fit_end": return ImageView.ScaleType.FIT_END;
            case "fit_xy": return ImageView.ScaleType.FIT_XY;
            case "center_inside": return ImageView.ScaleType.CENTER_INSIDE;
            default: return ImageView.ScaleType.FIT_CENTER;
        }
    }


    static String viewType(String type, JSONObject props) throws JSONException {
        String viewType = "custom".equals(type)
                ? "custom:" + props.getString("control") : type;
        if ("progress".equals(type)) {
            viewType = "progress:" + props.optString("style", "horizontal");
        }
        return viewType;
    }

    static ViewGroup childHost(PythonUI2Renderer renderer, View view, String type,
                               JSONObject props) throws JSONException {
        if ("scroll".equals(type)) return (ViewGroup) ((ScrollView) view).getChildAt(0);
        if ("horizontal_scroll".equals(type)) {
            return (ViewGroup) ((HorizontalScrollView) view).getChildAt(0);
        }
        if ("column".equals(type) || "row".equals(type) || "card".equals(type)
                || "radio_group".equals(type) || "box".equals(type)
                || "grid".equals(type)) {
            return (ViewGroup) view;
        }
        if ("custom".equals(type)) return renderer.requireControl(props).childHost(view);
        return null;
    }
}
