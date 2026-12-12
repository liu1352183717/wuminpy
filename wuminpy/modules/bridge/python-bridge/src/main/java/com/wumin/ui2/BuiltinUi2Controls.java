package com.wumin.ui2;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.RadioGroup;
import android.widget.RatingBar;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * 内置控件的注册中心：UI2 渲染器与 UiBatchBuilder 共用这里的 View 创建逻辑。
 * 只负责创建和简单属性；事件与复杂布局仍由各自的调用方处理，保证协议不变。
 */
final class BuiltinUi2Controls {
    private BuiltinUi2Controls() {
    }

    private interface ViewFactory {
        View create(Context context);
    }

    private interface PropUpdater {
        void update(View view, JSONObject props);
    }

    private static final class SimpleControl implements PythonUI2Control {
        private final ViewFactory factory;
        private final PropUpdater updater;

        SimpleControl(ViewFactory factory, PropUpdater updater) {
            this.factory = factory;
            this.updater = updater;
        }

        @Override public View create(Context context) {
            return factory.create(context);
        }

        @Override public void update(View view, JSONObject props, JSONObject previousProps) {
            if (updater != null && props != null) updater.update(view, props);
        }
    }

    static void install() {
        ViewFactory linear = context -> new LinearLayout(context);
        ViewFactory button = context -> new Button(context);
        ViewFactory text = context -> new TextView(context);
        ViewFactory edit = context -> new EditText(context);
        ViewFactory check = context -> new CheckBox(context);
        ViewFactory toggle = context -> new Switch(context);
        ViewFactory slider = context -> new SeekBar(context);
        ViewFactory image = context -> new ImageView(context);
        ViewFactory plain = context -> new View(context);

        PropUpdater checked = (view, props) -> {
            if (props.has("checked") && view instanceof android.widget.CompoundButton) {
                ((android.widget.CompoundButton) view).setChecked(props.optBoolean("checked"));
            }
        };
        PropUpdater orientation = (view, props) -> {
            if (view instanceof LinearLayout) {
                ((LinearLayout) view).setOrientation("h".equals(props.optString("ori", "v"))
                        ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            }
        };
        PropUpdater input = (view, props) -> {
            if (!(view instanceof EditText)) return;
            EditText editText = (EditText) view;
            if (props.has("hint")) editText.setHint(props.optString("hint"));
            if (props.has("input")) editText.setInputType(props.optInt("input"));
        };
        PropUpdater imageProps = (view, props) -> {
            if (!(view instanceof ImageView)) return;
            ImageView imageView = (ImageView) view;
            if (props.has("res")) imageView.setImageResource(props.optInt("res"));
            if (props.has("scale")) {
                int index = props.optInt("scale");
                ImageView.ScaleType[] types = ImageView.ScaleType.values();
                if (index >= 0 && index < types.length) imageView.setScaleType(types[index]);
            }
        };
        PropUpdater range = (view, props) -> {
            if (!(view instanceof SeekBar)) return;
            SeekBar seekBar = (SeekBar) view;
            if (props.has("max")) seekBar.setMax(props.optInt("max", 100));
            if (props.has("progress")) seekBar.setProgress(props.optInt("progress", 0));
        };

        register("column", linear, null);
        register("row", linear, null);
        register("card", linear, null);
        register("box", context -> new FrameLayout(context), null);
        register("grid", context -> new GridLayout(context), null);
        register("text", text, null);
        register("button", button, null);
        register("date_picker", button, null);
        register("time_picker", button, null);
        register("alert_dialog", button, null);
        register("popup_menu", button, null);
        register("icon_button", context -> new ImageButton(context), null);
        register("input", edit, input);
        register("switch", toggle, checked);
        register("checkbox", check, checked);
        register("radio_group", context -> new RadioGroup(context), null);
        register("slider", slider, range);
        register("dropdown", context -> new Spinner(context), null);
        register("rating_bar", context -> new RatingBar(context), null);
        register("number_picker", context -> new NumberPicker(context), null);
        register("image", image, imageProps);
        register("spacer", plain, null);
        register("divider", plain, null);

        register("Text", text, null);
        register("Button", button, null);
        register("EditText", edit, input);
        register("CheckBox", check, checked);
        register("Image", image, imageProps);
        register("Switch", toggle, checked);
        register("Slider", slider, range);
        register("Frame", context -> new FrameLayout(context), null);
        register("Spacer", plain, null);
        register("Divider", plain, null);
        register("Linear", linear, orientation);
    }

    private static void register(String name, ViewFactory factory, PropUpdater updater) {
        PythonUI2ControlRegistry.registerBuiltin(name, new SimpleControl(factory, updater));
    }
}
