package io.github.xleaptic;

import android.content.Context;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** T12 统一表单输入样式：标签上置、距输入框 6dp、标签 13sp、输入框高 48dp / 圆角 12dp。 */
final class FormUi {
    private FormUi() {}

    static TextView label(Context ctx, Ui ui, String text) {
        return ui.text(text, UiSpec.INPUT_LABEL_SP, Ui.TEXT2, true);
    }

    static EditText input(Context ctx, Ui ui, String hint, String value, int inputType) {
        EditText e = new EditText(ctx);
        e.setTextSize(15);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.TEXT3);
        e.setHint(hint == null ? "" : hint);
        if (value != null) e.setText(value);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setIncludeFontPadding(false);
        e.setBackground(ui.outline(Ui.CARD2, Ui.LINE, 1f, UiSpec.INPUT_RADIUS_DP));
        int pad = ui.dp(14);
        e.setPadding(pad, 0, pad, 0);
        e.setMinHeight(ui.dp(UiSpec.INPUT_HEIGHT_DP));
        e.setMinimumHeight(ui.dp(UiSpec.INPUT_HEIGHT_DP));
        e.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(UiSpec.INPUT_HEIGHT_DP)));
        return e;
    }

    static void addField(LinearLayout parent, Ui ui, String label, EditText input) {
        parent.addView(label(parent.getContext(), ui, label));
        ui.gap(parent, UiSpec.INPUT_LABEL_GAP_DP);
        parent.addView(input, new LinearLayout.LayoutParams(-1, ui.dp(UiSpec.INPUT_HEIGHT_DP)));
    }
}