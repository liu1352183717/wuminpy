package com.wumin.ui2;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RatingBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.TimePicker;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import com.wumin.python.bridge.R;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class PythonUI2Renderer {
    final Context context;
    final Map<String, View> views = new HashMap<>();
    final Map<String, String> viewTypes = new HashMap<>();
    final Map<String, JSONObject> previousProps = new HashMap<>();
    PythonUI2EventSink eventSink;

    PythonUI2Renderer(Context context) {
        this.context = context;
    }

    void render(ViewGroup root, String json, PythonUI2EventSink sink) throws JSONException {
        JSONObject spec = new JSONObject(json);
        eventSink = sink;
        Set<String> retained = new HashSet<>();
        View view = build(spec, retained);
        if (root.getChildCount() != 1 || root.getChildAt(0) != view) {
            detach(view);
            root.removeAllViews();
            root.addView(view, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
        }
        views.keySet().retainAll(retained);
        viewTypes.keySet().retainAll(retained);
        previousProps.keySet().retainAll(retained);
    }

    View build(JSONObject node, Set<String> retained) throws JSONException {
        String key = node.getString("key");
        String type = node.getString("type");
        JSONObject props = node.optJSONObject("props");
        if (props == null) props = new JSONObject();
        String viewType = PythonUI2TypeBehavior.viewType(type, props);
        JSONArray children = node.optJSONArray("children");
        if (children == null) children = new JSONArray();

        View view = views.get(key);
        boolean created = view == null || !viewType.equals(viewTypes.get(key));
        if (view == null || !viewType.equals(viewTypes.get(key))) {
            if (view != null) detach(view);
            view = create(type, props, key);
            views.put(key, view);
            viewTypes.put(key, viewType);
        }
        retained.add(key);
        PythonUI2TypeBehavior.bindAndClick(this, view, type, key, created, props);
        apply(view, type, key, props, created ? null : previousProps.get(key));
        previousProps.put(key, new JSONObject(props.toString()));

        ViewGroup childHost = childHost(view, type, props);
        if (childHost != null) reconcile(childHost, children, props, retained);
        return view;
    }

    View create(String type, JSONObject props, String key) throws JSONException {
        PythonUI2Control builtin = PythonUI2ControlRegistry.getBuiltin(type);
        if (builtin != null) {
            View builtinView = builtin.create(context);
            if (builtinView != null) return builtinView;
        }
        switch (type) {
            case "scroll":
                ScrollView scroll = new ScrollView(context);
                scroll.setFillViewport(true);
                LinearLayout content = new LinearLayout(context);
                content.setOrientation(LinearLayout.VERTICAL);
                scroll.addView(content, new ScrollView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                ));
                return scroll;
            case "horizontal_scroll":
                HorizontalScrollView horizontalScroll = new HorizontalScrollView(context);
                horizontalScroll.setFillViewport(true);
                horizontalScroll.addView(new FrameLayout(context), new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                ));
                return horizontalScroll;
            case "radio_button":
                RadioButton radioButton = new RadioButton(context);
                radioButton.setId(View.generateViewId());
                return radioButton;
            case "lazy_list":
                RecyclerView list = new RecyclerView(context);
                list.setLayoutManager(new LinearLayoutManager(context));
                list.setAdapter(new StringListAdapter(context, value ->
                        dispatch(key, "select", value)));
                return list;
            case "progress":
                return new ProgressBar(context, null,
                        "circular".equals(props.optString("style", "horizontal"))
                                ? android.R.attr.progressBarStyle
                                : android.R.attr.progressBarStyleHorizontal);
            case "web_view":
                WebView webView = new WebView(context);
                webView.setWebViewClient(new WebViewClient());
                return webView;
            case "custom":
                View customView = requireControl(props).create(context);
                if (customView == null) {
                    throw new IllegalStateException("UI2 control returned a null View: "
                            + props.getString("control"));
                }
                return customView;
            default:
                throw new IllegalArgumentException("Unsupported UI2 node type: " + type);
        }
    }

    ViewGroup childHost(View view, String type, JSONObject props) throws JSONException {
        return PythonUI2TypeBehavior.childHost(this, view, type, props);
    }
    void apply(View view, String type, String key, JSONObject props,
                       JSONObject oldProps) throws JSONException {
        PythonUI2TypeBehavior.applyCustomUpdate(this, view, type, props, oldProps);
        view.setTag(key);
        if (changed(oldProps, props, "content_description")) {
            String description = PythonUI2TypeBehavior.stringValue(props, "content_description", "");
            view.setContentDescription(description.isEmpty() ? null : description);
        }
        int visibility = props.optBoolean("visible", true) ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
        if (changed(oldProps, props, "background") || changed(oldProps, props, "radius")) {
            try {
                if (props.has("background")) {
                    int color = Color.parseColor(props.getString("background"));
                    if (props.has("radius") && props.optDouble("radius", 0) > 0) {
                        GradientDrawable shape = new GradientDrawable();
                        shape.setColor(color);
                        shape.setCornerRadius(dp((float) props.optDouble("radius", 0)));
                        view.setBackground(shape);
                    } else {
                        view.setBackgroundColor(color);
                    }
                } else {
                    view.setBackgroundColor(Color.TRANSPARENT);
                }
            } catch (IllegalArgumentException ignored) {
                view.setBackgroundColor(Color.TRANSPARENT);
            }
        }
        PythonUI2TypeBehavior.apply(this, view, type, key, props, oldProps);

    }

    void reconcile(ViewGroup host, JSONArray children, JSONObject props,
                           Set<String> retained) throws JSONException {
        java.util.ArrayList<View> desired = new java.util.ArrayList<>(children.length());
        for (int i = 0; i < children.length(); i++) {
            JSONObject childNode = children.getJSONObject(i);
            View child = build(childNode, retained);
            detachFromOtherParent(child, host);
            desired.add(child);
        }

        for (int i = 0; i < desired.size(); i++) {
            View child = desired.get(i);
            if (i < host.getChildCount() && host.getChildAt(i) == child) {
                ViewGroup.LayoutParams desiredParams = childLayoutParams(
                        host, child, children.optJSONObject(i), props, i);
                if (!sameLayoutParams(host.getChildAt(i).getLayoutParams(), desiredParams)) {
                    host.getChildAt(i).setLayoutParams(desiredParams);
                }
                continue;
            }
            detach(child);
            host.addView(child, Math.min(i, host.getChildCount()), childLayoutParams(
                    host, child, children.optJSONObject(i), props, i));
        }
        while (host.getChildCount() > desired.size()) {
            host.removeViewAt(host.getChildCount() - 1);
        }
        if (host instanceof RadioGroup) {
            String selected = props.optString("value", "");
            int selectedId = -1;
            for (int i = 0; i < host.getChildCount(); i++) {
                View child = host.getChildAt(i);
                Object option = child.getTag(R.id.python_ui2_radio_option);
                if (selected.equals(option)) {
                    selectedId = child.getId();
                    break;
                }
            }
            RadioGroup group = (RadioGroup) host;
            if (group.getCheckedRadioButtonId() != selectedId) {
                group.setTag(R.id.python_ui2_radio_suppress, Boolean.TRUE);
                group.check(selectedId);
                group.setTag(R.id.python_ui2_radio_suppress, null);
            }
        }
    }

    ViewGroup.LayoutParams childLayoutParams(ViewGroup parent, View child,
                                                     JSONObject childNode, JSONObject parentProps,
                                                     int index) {
        JSONObject childProps = childNode == null ? new JSONObject() : childNode.optJSONObject("props");
        if (childProps == null) childProps = new JSONObject();
        int width = dimension(childProps, "width", ViewGroup.LayoutParams.MATCH_PARENT);
        int height = dimension(childProps, "height", ViewGroup.LayoutParams.WRAP_CONTENT);
        int spacing = dp((float) parentProps.optDouble("spacing", 0));
        int left = margin(childProps, "left", "margin");
        int top = margin(childProps, "top", "margin");
        int right = margin(childProps, "right", "margin");
        int bottom = margin(childProps, "bottom", "margin");
        if (parent instanceof FrameLayout) {
            FrameLayout.LayoutParams result = new FrameLayout.LayoutParams(width, height);
            result.gravity = PythonUI2TypeBehavior.layoutGravity(childProps.optString("layout_gravity", "top_start"));
            result.setMargins(left, top, right, bottom);
            return result;
        }
        if (parent instanceof GridLayout) {
            GridLayout grid = (GridLayout) parent;
            int columns = Math.max(1, parentProps.optInt("columns", 2));
            int row = index / columns;
            int column = index % columns;
            GridLayout.Spec rowSpec = GridLayout.spec(row);
            GridLayout.Spec columnSpec = childProps.has("width")
                    ? GridLayout.spec(column) : GridLayout.spec(column, 1f);
            GridLayout.LayoutParams result = new GridLayout.LayoutParams(rowSpec, columnSpec);
            result.width = childProps.has("width") ? width : 0;
            result.height = height;
            int halfSpacing = spacing / 2;
            result.setMargins(left + halfSpacing, top + halfSpacing,
                    right + halfSpacing, bottom + halfSpacing);
            return result;
        }
        if (parent instanceof LinearLayout) {
            LinearLayout.LayoutParams result = new LinearLayout.LayoutParams(
                    width,
                    height
            );
            if (childProps.has("weight")) {
                result.weight = (float) Math.max(0, childProps.optDouble("weight", 0));
            }
            if (((LinearLayout) parent).getOrientation() == LinearLayout.HORIZONTAL) {
                if (!childProps.has("width") && !childProps.has("weight")) {
                    result.width = 0;
                    result.weight = 1;
                }
                result.setMargins(left, top, right + spacing, bottom);
            } else {
                result.setMargins(left, top, right, bottom + spacing);
            }
            return result;
        }
        return new ViewGroup.LayoutParams(width, height);
    }

    int margin(JSONObject props, String side, String fallback) {
        String name = "margin_" + side;
        if (props.has(name)) return dp((float) props.optDouble(name, 0));
        return dp((float) props.optDouble(fallback, 0));
    }

    PythonUI2Control requireControl(JSONObject props) throws JSONException {
        String name = props.getString("control");
        PythonUI2Control control = PythonUI2ControlRegistry.get(name);
        if (control == null) {
            throw new IllegalArgumentException("No UI2 control registered as: " + name);
        }
        return control;
    }

    int dimension(JSONObject props, String name, int fallback) {
        if (!props.has(name)) return fallback;
        Object value = props.opt(name);
        if (value instanceof Number) return dp(((Number) value).floatValue());
        if ("match".equals(value)) return ViewGroup.LayoutParams.MATCH_PARENT;
        if ("wrap".equals(value)) return ViewGroup.LayoutParams.WRAP_CONTENT;
        return fallback;
    }

    int dp(float value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    boolean changed(JSONObject previous, JSONObject current, String name) {
        Object oldValue = previous == null ? null : previous.opt(name);
        Object newValue = current.opt(name);
        return !Objects.equals(oldValue, newValue);
    }

    boolean sameLayoutParams(ViewGroup.LayoutParams left, ViewGroup.LayoutParams right) {
        if (left == null || right == null || left.width != right.width || left.height != right.height) {
            return false;
        }
        if (left instanceof LinearLayout.LayoutParams && right instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams a = (LinearLayout.LayoutParams) left;
            LinearLayout.LayoutParams b = (LinearLayout.LayoutParams) right;
            return a.weight == b.weight && a.leftMargin == b.leftMargin
                    && a.topMargin == b.topMargin && a.rightMargin == b.rightMargin
                    && a.bottomMargin == b.bottomMargin;
        }
        if (left instanceof FrameLayout.LayoutParams && right instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams a = (FrameLayout.LayoutParams) left;
            FrameLayout.LayoutParams b = (FrameLayout.LayoutParams) right;
            return a.gravity == b.gravity && a.leftMargin == b.leftMargin
                    && a.topMargin == b.topMargin && a.rightMargin == b.rightMargin
                    && a.bottomMargin == b.bottomMargin;
        }
        if (left instanceof GridLayout.LayoutParams && right instanceof GridLayout.LayoutParams) {
            return false;
        }
        return true;
    }

    void dispatch(String key, String event, String value) {
        if (eventSink != null) eventSink.onEvent(key, event, value);
    }

    static void detachFromOtherParent(View view, ViewGroup parent) {
        if (view.getParent() instanceof ViewGroup && view.getParent() != parent) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    static void detach(View view) {
        if (view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    interface OnRowSelected {
        void onSelected(String value);
    }

    static final class StringListAdapter
            extends RecyclerView.Adapter<StringListAdapter.RowHolder> {
        final Context context;
        final ArrayList<String> items = new ArrayList<>();
        OnRowSelected onSelect;
        int rowHeightPx;

        StringListAdapter(Context context, OnRowSelected onSelect) {
            this.context = context;
            this.onSelect = onSelect;
            this.rowHeightPx = (int) (48 * context.getResources().getDisplayMetrics().density + 0.5f);
        }

        void setOnSelect(OnRowSelected listener) {
            onSelect = listener;
        }

        void setItems(JSONArray values, int rowHeightPixels) {
            ArrayList<String> updated = new ArrayList<>();
            if (values != null) {
                for (int i = 0; i < values.length(); i++) {
                    updated.add(values.optString(i, ""));
                }
            }
            boolean changed = !items.equals(updated) || rowHeightPx != rowHeightPixels;
            if (!changed) return;
            items.clear();
            items.addAll(updated);
            rowHeightPx = rowHeightPixels;
            notifyDataSetChanged();
        }

        @Override
        public RowHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            TextView row = new TextView(context);
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            int horizontal = (int) (16 * context.getResources().getDisplayMetrics().density + 0.5f);
            row.setPadding(horizontal, 0, horizontal, 0);
            row.setBackgroundResource(android.R.drawable.list_selector_background);
            row.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeightPx));
            return new RowHolder(row);
        }

        @Override
        public void onBindViewHolder(RowHolder holder, int position) {
            String value = items.get(position);
            holder.text.setText(value);
            ViewGroup.LayoutParams params = holder.text.getLayoutParams();
            if (params != null && params.height != rowHeightPx) {
                params.height = rowHeightPx;
                holder.text.setLayoutParams(params);
            }
            holder.text.setOnClickListener(view -> {
                if (onSelect != null) onSelect.onSelected(value);
            });
        }

        @Override public int getItemCount() {
            return items.size();
        }

        static final class RowHolder extends RecyclerView.ViewHolder {
            final TextView text;
            RowHolder(TextView text) {
                super(text);
                this.text = text;
            }
        }
    }
}
