package app.plait.design.views;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * plait-design for apps built on Android views (the AOSP forks): the same parts, sizes and colour roles as the Compose
 * library. Plain Java on the platform only, so it builds under Soong as it is. Text is at least 12 sp.
 */
public final class PlaitViews {
    private PlaitViews() {}

    public enum Tone { NEUTRAL, SUCCESS, WARNING, DANGER, ACCENT }
    public enum ButtonKind { PRIMARY, TONAL, TEXT }

    // ---- bottom bar ----

    public static final int BAR_HEIGHT_DP = 80;

    /** The bottom bar: 80 dp on surfaceContainerLow. Add {@link #navItem}s or {@link #actionTile}s. */
    public static LinearLayout bar(Context context) {
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        styleBar(bar);
        return bar;
    }

    /** Makes a view that is already in a layout a {@link #bar}. */
    public static void styleBar(View bar) {
        bar.setBackgroundColor(color(bar.getContext(), R.color.plait_surface_container_low));
        bar.setMinimumHeight(dp(bar.getContext(), BAR_HEIGHT_DP));
    }

    /**
     * A section of the bar: a 24 dp icon in a 64 x 32 dp pill, a count on it ({@code badge}), and a label. Select it later
     * with {@link #setNavSelected}.
     */
    public static LinearLayout navItem(Context context, int icon, CharSequence label, boolean selected, int badge,
            View.OnClickListener onClick) {
        LinearLayout item = column(context);
        item.setGravity(Gravity.CENTER);
        item.setContentDescription(badge > 0 ? label + ", " + badge : label);
        item.setFocusable(true);
        item.setOnClickListener(onClick);
        item.setMinimumHeight(dp(context, BAR_HEIGHT_DP));
        FrameLayout pill = new FrameLayout(context);
        pill.setDuplicateParentStateEnabled(true);
        Drawable tint = context.getDrawable(R.drawable.plait_nav_pill);
        pill.setBackground(new RippleDrawable(ColorStateList.valueOf(alpha(color(context, R.color.plait_primary), 0.16f)), tint,
                shape(context, 0xffffffff, 16)));
        pill.addView(icon(context, icon, 0), new FrameLayout.LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER));
        if (badge > 0) {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 18), Gravity.CENTER_HORIZONTAL);
            p.setMarginStart(dp(context, 14));
            pill.addView(badge(context, badge), p);
        }
        item.addView(pill, new LinearLayout.LayoutParams(dp(context, 64), dp(context, 32)));
        TextView text = text(context, label, 12, R.color.plait_on_surface_variant, true);
        text.setPadding(0, dp(context, 4), 0, 0);
        text.setGravity(Gravity.CENTER);
        text.setSingleLine();
        item.addView(text);
        item.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        setNavSelected(item, selected);
        return item;
    }

    public static void setNavSelected(LinearLayout item, boolean selected) {
        Context context = item.getContext();
        item.setSelected(selected);
        ImageView icon = (ImageView) ((FrameLayout) item.getChildAt(0)).getChildAt(0);
        icon.setImageTintList(ColorStateList.valueOf(
                color(context, selected ? R.color.plait_primary : R.color.plait_on_surface_variant)));
        ((TextView) item.getChildAt(1)).setTextColor(
                color(context, selected ? R.color.plait_on_surface : R.color.plait_on_surface_variant));
    }

    /** A count: the accent with its own text colour. */
    public static TextView badge(Context context, int count) {
        TextView text = text(context, count > 99 ? "99+" : String.valueOf(count), 12, R.color.plait_on_primary, true);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        text.setMinWidth(dp(context, 18));
        text.setMinHeight(dp(context, 18));
        text.setPadding(dp(context, 5), 0, dp(context, 5), 0);
        text.setBackgroundResource(R.drawable.plait_badge);
        return text;
    }

    /** A 40 dp tonal tile in a 48 dp touch target; {@code main} is the screen's one solid action. */
    public static ImageButton actionTile(Context context, int icon, CharSequence description, boolean main, View.OnClickListener onClick) {
        ImageButton button = new ImageButton(context);
        styleActionTile(button, icon, description, main);
        button.setOnClickListener(onClick);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        return button;
    }

    /** Makes a button that is already in a layout an {@link #actionTile}. */
    public static void styleActionTile(ImageButton button, int icon, CharSequence description, boolean main) {
        Context context = button.getContext();
        int container = color(context, main ? R.color.plait_primary : R.color.plait_primary_container);
        int content = color(context, main ? R.color.plait_on_primary : R.color.plait_on_primary_container);
        button.setImageResource(icon);
        button.setImageTintList(ColorStateList.valueOf(content));
        button.setBackground(new InsetDrawable(ripple(content, shape(context, container, 12)), dp(context, 4)));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setMinimumWidth(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setContentDescription(description);
        button.setTooltipText(description);
    }

    /** A screen's title. */
    public static void styleTitle(TextView title) {
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        title.setTextColor(color(title.getContext(), R.color.plait_on_surface));
        line(title);
    }

    // ---- buttons ----

    public static TextView button(Context context, CharSequence label, ButtonKind kind, View.OnClickListener onClick) {
        int container = kind == ButtonKind.PRIMARY ? color(context, R.color.plait_primary)
                : kind == ButtonKind.TONAL ? color(context, R.color.plait_surface_container_highest) : 0;
        int content = kind == ButtonKind.PRIMARY ? R.color.plait_on_primary
                : kind == ButtonKind.TONAL ? R.color.plait_on_surface : R.color.plait_primary;
        TextView button = text(context, label, 14, content, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(context, 48));
        button.setPadding(dp(context, 20), 0, dp(context, 20), 0);
        button.setBackground(ripple(color(context, content), shape(context, container, 10)));
        button.setOnClickListener(onClick);
        return button;
    }

    /** The floating button: 56 dp, 16 dp corners, the primary container. */
    public static ImageButton fab(Context context, int icon, CharSequence description, View.OnClickListener onClick) {
        ImageButton fab = actionTile(context, icon, description, false, onClick);
        fab.setBackground(ripple(color(context, R.color.plait_on_primary_container),
                shape(context, color(context, R.color.plait_primary_container), 16)));
        fab.setLayoutParams(new LinearLayout.LayoutParams(dp(context, 56), dp(context, 56)));
        return fab;
    }

    public static TextView filterChip(Context context, CharSequence label, boolean selected, View.OnClickListener onClick) {
        int accent = color(context, R.color.plait_primary);
        TextView chip = text(context, label, 14, selected ? R.color.plait_primary : R.color.plait_on_surface_variant, true);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(context, 36));
        chip.setPadding(dp(context, 16), 0, dp(context, 16), 0);
        chip.setBackground(ripple(accent, shape(context, selected ? alpha(accent, tint(context)) : 0, 18)));
        chip.setSelected(selected);
        chip.setOnClickListener(onClick);
        return chip;
    }

    /** A small status label: tinted, never a solid colour. */
    public static TextView stateChip(Context context, CharSequence label, Tone tone) {
        int bg, fg;
        switch (tone) {
            case SUCCESS: bg = color(context, R.color.plait_success_container); fg = R.color.plait_success; break;
            case WARNING: bg = color(context, R.color.plait_warning_container); fg = R.color.plait_warning; break;
            case DANGER: bg = alpha(color(context, R.color.plait_error), tint(context)); fg = R.color.plait_error; break;
            case ACCENT: bg = alpha(color(context, R.color.plait_primary), tint(context)); fg = R.color.plait_primary; break;
            default: bg = color(context, R.color.plait_surface_container_highest); fg = R.color.plait_on_surface_variant;
        }
        TextView chip = text(context, label, 12, fg, true);
        chip.setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4));
        chip.setBackground(shape(context, bg, 12));
        return chip;
    }

    // ---- lists ----

    public static TextView sectionLabel(Context context, CharSequence label) {
        TextView text = text(context, label, 14, R.color.plait_on_surface_variant, true);
        text.setPadding(dp(context, 8), dp(context, 16), dp(context, 8), dp(context, 6));
        return text;
    }

    /** One rounded card of rows, with hairlines between them. */
    public static LinearLayout group(Context context, View... rows) {
        LinearLayout group = column(context);
        group.setBackground(shape(context, color(context, R.color.plait_surface_container), 14));
        group.setClipToOutline(true);
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) {
                View line = new View(context);
                line.setBackgroundColor(alpha(color(context, R.color.plait_outline_variant), 0.5f));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 1)));
                p.setMarginStart(dp(context, 68));
                group.addView(line, p);
            }
            group.addView(rows[i]);
        }
        return group;
    }

    /** One row's part of a {@link #group}'s card, for lists that draw their own rows: round only at the group's ends. */
    public static GradientDrawable groupRow(Context context, boolean first, boolean last) {
        GradientDrawable surface = rounded(context, R.color.plait_surface_container, 0);
        float top = first ? dp(context, 14) : 0;
        float bottom = last ? dp(context, 14) : 0;
        surface.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
        return surface;
    }

    /** A row: {@code lead} (a {@link #tonalTile}, an {@link #avatar}) and {@code trailing} may be null. */
    public static LinearLayout row(Context context, View lead, CharSequence title, CharSequence subtitle, View trailing,
            View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 60));
        row.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8));
        if (lead != null) row.addView(lead, new LinearLayout.LayoutParams(dp(context, 40), dp(context, 40)));
        LinearLayout lines = column(context);
        lines.addView(line(text(context, title, 16, R.color.plait_on_surface, false)));
        if (subtitle != null) lines.addView(line(text(context, subtitle, 14, R.color.plait_on_surface_variant, false)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        p.setMarginStart(lead == null ? 0 : dp(context, 14));
        p.setMarginEnd(dp(context, 14));
        row.addView(lines, p);
        if (trailing != null) row.addView(trailing);
        if (onClick != null) {
            row.setOnClickListener(onClick);
            row.setBackground(ripple(color(context, R.color.plait_on_surface), shape(context, 0, 0)));
        }
        return row;
    }

    public static Switch toggle(Context context, boolean on) {
        Switch toggle = new Switch(context);
        toggle.setChecked(on);
        // Drawn here: the platform's own track takes a tint at part strength, which a dark surface swallows
        StateListDrawable track = new StateListDrawable();
        GradientDrawable trackOn = shape(context, color(context, R.color.plait_primary), 16);
        GradientDrawable trackOff = shape(context, color(context, R.color.plait_surface_container_highest), 16);
        trackOff.setStroke(dp(context, 2), color(context, R.color.plait_outline));
        // StateListDrawable takes its size from its states
        for (GradientDrawable d : new GradientDrawable[] {trackOn, trackOff}) d.setSize(dp(context, 52), dp(context, 32));
        track.addState(new int[] {android.R.attr.state_checked}, trackOn);
        track.addState(new int[0], trackOff);
        toggle.setTrackDrawable(track);
        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[] {android.R.attr.state_checked}, thumb(context, R.color.plait_on_primary, 24));
        thumb.addState(new int[0], thumb(context, R.color.plait_outline, 16));
        toggle.setThumbDrawable(thumb);
        toggle.setSwitchMinWidth(dp(context, 52));
        toggle.setThumbTextPadding(0);
        toggle.setShowText(false);
        return toggle;
    }

    /** A slider; the unfilled part is the outline variant, as the Compose PlaitSlider. */
    public static SeekBar slider(Context context, int max) {
        SeekBar slider = new SeekBar(context);
        slider.setMax(max);
        ColorStateList accent = ColorStateList.valueOf(color(context, R.color.plait_primary));
        slider.setProgressTintList(accent);
        slider.setThumbTintList(accent);
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(color(context, R.color.plait_outline_variant)));
        return slider;
    }

    /** A thumb of the given size in the middle of a 32 dp box (the track's height). */
    private static Drawable thumb(Context context, int color, int sizeDp) {
        GradientDrawable dot = shape(context, color(context, color), sizeDp / 2);
        dot.setSize(dp(context, sizeDp), dp(context, sizeDp));
        // Not an InsetDrawable: Switch takes that one's insets as optical and shrinks the track by them
        android.graphics.drawable.LayerDrawable box = new android.graphics.drawable.LayerDrawable(new Drawable[] {dot});
        int inset = dp(context, (32 - sizeDp) / 2);
        box.setLayerInset(0, inset, inset, inset, inset);
        return box;
    }

    /** The tinted square behind every system icon. */
    public static FrameLayout tonalTile(Context context, int icon) {
        FrameLayout tile = new FrameLayout(context);
        tile.setBackground(shape(context, color(context, R.color.plait_primary_container), 12));
        tile.addView(icon(context, icon, color(context, R.color.plait_on_primary_container)),
                new FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.CENTER));
        return tile;
    }

    /** A person: their initial, on the tone the Compose PlaitAvatar gives the same key. */
    public static TextView avatar(Context context, String name, String key) {
        int bg, fg;
        switch (avatarTone(key)) {
            case 0: bg = color(context, R.color.plait_primary_container); fg = R.color.plait_on_primary_container; break;
            case 1: bg = color(context, R.color.plait_secondary_container); fg = R.color.plait_on_secondary_container; break;
            default: bg = alpha(color(context, R.color.plait_tertiary), tint(context)); fg = R.color.plait_tertiary;
        }
        TextView avatar = text(context, name.isEmpty() ? "" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT), 16, fg, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(shape(context, bg, 20));
        return avatar;
    }

    /** Which avatar tone a person gets, as the Compose avatarTone: an index into plait_avatar_colors. */
    public static int avatarTone(String key) {
        return Math.floorMod(key.trim().toLowerCase(java.util.Locale.ROOT).hashCode(), 3);
    }

    public static EditText searchField(Context context, CharSequence hint, int icon) {
        EditText field = new EditText(context);
        field.setHint(hint);
        field.setSingleLine();
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        field.setTextColor(color(context, R.color.plait_on_surface));
        field.setHintTextColor(color(context, R.color.plait_on_surface_variant));
        field.setMinHeight(dp(context, 48));
        field.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        field.setCompoundDrawablePadding(dp(context, 10));
        Drawable search = context.getDrawable(icon).mutate();
        search.setTint(color(context, R.color.plait_on_surface_variant));
        search.setBounds(0, 0, dp(context, 20), dp(context, 20));
        field.setCompoundDrawablesRelative(search, null, null, null);
        field.setBackgroundResource(R.drawable.plait_search_field);
        return field;
    }

    // ---- parts ----

    public static int color(Context context, int role) { return context.getColor(role); }

    public static int dp(Context context, int value) { return dp(context, (float) value); }

    public static int dp(Context context, float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    private static int alpha(int color, float alpha) { return (color & 0xFFFFFF) | (Math.round(alpha * 255) << 24); }

    /** As PlaitExtras.tint: how strong a tint sits behind text of its own colour. */
    private static float tint(Context context) {
        boolean dark = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return dark ? 0.16f : 0.08f;
    }

    private static GradientDrawable shape(Context context, int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        return shape;
    }

    /** A colour role in a rounded shape. */
    public static GradientDrawable rounded(Context context, int role, int radiusDp) { return shape(context, color(context, role), radiusDp); }

    private static Drawable ripple(int content, Drawable shape) { return new RippleDrawable(ColorStateList.valueOf(alpha(content, 0.2f)), shape, null); }

    private static ImageView icon(Context context, int icon, int tint) {
        ImageView image = new ImageView(context);
        image.setImageResource(icon);
        if (tint != 0) image.setImageTintList(ColorStateList.valueOf(tint));
        return image;
    }

    private static TextView text(Context context, CharSequence label, int sp, int color, boolean medium) {
        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(color(context, color));
        text.setTypeface(Typeface.create(Typeface.DEFAULT, medium ? 500 : 400, false));
        return text;
    }

    private static TextView line(TextView text) {
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private static LinearLayout column(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }
}
