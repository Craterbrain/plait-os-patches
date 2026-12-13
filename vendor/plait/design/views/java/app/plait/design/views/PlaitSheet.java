/*
 * SPDX-FileCopyrightText: PlaitOS
 * SPDX-License-Identifier: Apache-2.0
 */

package app.plait.design.views;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.function.Consumer;

/**
 * PlaitOS: plait-design's PlaitSheet for apps built on Android views: pickers, details and quick settings slide up from the bottom on the raised surface
 * with 28 dp top corners and a handle, an optional title, and rows from the guide (ListRow with a
 * tonal tile, SwitchRow, a label over a value). Confirmations stay AlertDialogs.
 */
public final class PlaitSheet {
    private final Context mContext;
    private final Dialog mDialog;
    private final LinearLayout mContent;

    public PlaitSheet(Context context, CharSequence title) {
        mContext = context;
        mDialog = new Dialog(context);
        mDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(context);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundResource(R.drawable.plait_sheet);
        sheet.setPadding(dp(16), dp(10), dp(16), dp(24));

        View handle = new View(context);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(2));
        pill.setColor(context.getColor(R.color.plait_on_surface_variant));
        handle.setBackground(pill);
        handle.setAlpha(0.4f);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(32), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(14);
        sheet.addView(handle, handleParams);

        if (title != null) {
            TextView heading = text(title, 22, R.color.plait_on_surface);
            heading.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
            heading.setPadding(dp(4), 0, dp(4), dp(8));
            sheet.addView(heading);
        }

        mContent = new LinearLayout(context);
        mContent.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(mContent);
        sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // Short sheets open fully; a long one stops at 85 % of the screen and scrolls
        FrameLayout limiter = new FrameLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.85f);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(
                        Math.min(max, MeasureSpec.getSize(heightSpec)), MeasureSpec.AT_MOST));
            }
        };
        limiter.addView(sheet);
        mDialog.setContentView(limiter);
        Window window = mDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.5f);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
            window.setNavigationBarColor(context.getColor(R.color.plait_surface_container_high));
        }
    }

    public PlaitSheet add(View view) {
        mContent.addView(view);
        return this;
    }

    public void show() {
        mDialog.show();
    }

    public void dismiss() {
        mDialog.dismiss();
    }

    /** A list row: tonal tile, title, optional second line; tapping runs onClick and closes. */
    public View row(int icon, CharSequence title, CharSequence subtitle, Runnable onClick) {
        LinearLayout row = rowContainer();
        if (icon != 0) {
            View tile = PlaitViews.tonalTile(mContext, icon);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(40), dp(40));
            params.setMarginEnd(dp(16));
            row.addView(tile, params);
        }
        row.addView(twoLines(title, subtitle, false), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.setOnClickListener(v -> {
            dismiss();
            if (onClick != null) onClick.run();
        });
        return row;
    }

    /** A switch row: the whole row toggles it. */
    public View switchRow(CharSequence title, CharSequence subtitle, boolean checked,
            Consumer<Boolean> onChange) {
        LinearLayout row = rowContainer();
        row.addView(twoLines(title, subtitle, false), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Switch toggle = PlaitViews.toggle(mContext, checked);
        toggle.setClickable(false);
        toggle.setFocusable(false);
        row.addView(toggle);
        row.setOnClickListener(v -> {
            toggle.setChecked(!toggle.isChecked());
            onChange.accept(toggle.isChecked());
        });
        return row;
    }

    /** A detail: a muted label over its value (selectable, so it can be copied). */
    public View detail(CharSequence label, CharSequence value) {
        View lines = twoLines(value, label, true);
        lines.setPadding(dp(4), dp(8), dp(4), dp(8));
        return lines;
    }

    /** A section label over a group of rows. */
    public View section(CharSequence label) {
        TextView text = text(label, 14, R.color.plait_primary);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        text.setPadding(dp(4), dp(16), dp(4), dp(4));
        return text;
    }

    /** A row of buttons at the end of the sheet; main = the one filled (primary) button. */
    public View buttons(CharSequence[] labels, boolean[] main, Runnable[] actions) {
        LinearLayout row = new LinearLayout(mContext);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        for (int i = 0; i < labels.length; i++) {
            TextView button = PlaitViews.button(mContext, labels[i],
                    main[i] ? PlaitViews.ButtonKind.PRIMARY : PlaitViews.ButtonKind.TONAL, null);
            final Runnable action = actions[i];
            button.setOnClickListener(v -> {
                dismiss();
                if (action != null) action.run();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(48));
            params.setMarginStart(dp(12));
            row.addView(button, params);
        }
        return row;
    }

    private LinearLayout rowContainer() {
        LinearLayout row = new LinearLayout(mContext);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(14));
        mask.setColor(0xffffffff);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(
                (mContext.getColor(R.color.plait_primary) & 0xffffff) | 0x29000000), null, mask));
        row.setClickable(true);
        row.setFocusable(true);
        return row;
    }

    /** Title 16 sp over a second line 14 sp (or, as a detail, the label small above the value). */
    private View twoLines(CharSequence first, CharSequence second, boolean labelAbove) {
        LinearLayout lines = new LinearLayout(mContext);
        lines.setOrientation(LinearLayout.VERTICAL);
        TextView main = text(first, 16, R.color.plait_on_surface);
        if (labelAbove) {
            TextView label = text(second, 12, R.color.plait_on_surface_variant);
            lines.addView(label);
            main.setTextIsSelectable(true);
            lines.addView(main);
        } else {
            lines.addView(main);
            if (second != null && second.length() > 0) {
                lines.addView(text(second, 14, R.color.plait_on_surface_variant));
            }
        }
        return lines;
    }

    private TextView text(CharSequence value, int sp, int color) {
        TextView text = new TextView(mContext);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(mContext.getColor(color));
        return text;
    }

    private int dp(int value) {
        return Math.round(value * mContext.getResources().getDisplayMetrics().density);
    }
}
