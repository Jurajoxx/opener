package app.opener;

import android.content.res.Configuration;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.SearchView;
import android.widget.TextView;
import app.opener.formats.Highlighter;
import app.opener.formats.TextFile;
import java.nio.charset.Charset;
import java.util.Arrays;

final class TextPane extends ListPane {
    private static final String[] CHARSETS = {"UTF-8", "UTF-16LE", "UTF-16BE", "windows-1250", "windows-1251",
            "windows-1252", "ISO-8859-2", "ISO-8859-15", "IBM852", "KOI8-R", "Shift_JIS", "GB18030", "EUC-KR"};
    //                                    comment     string      number      keyword     directive
    private static final int[] LIGHT = {0xff6a737d, 0xff22703a, 0xff005cc5, 0xffb3303c, 0xff6f42c1};
    private static final int[] DARK = {0xff8b949e, 0xff8fd19e, 0xff79c0ff, 0xffff8f87, 0xffd2a8ff};
    private static final int GUTTER_COLOR = 0xff8a8a8a;

    /** Text prepared on the worker thread. */
    static final class Data {
        final byte[] bytes;
        final String ext;
        final String note;
        final TextFile file;
        final Highlighter highlighter;
        /** Widest row in character cells. */
        final int widest;

        Data(byte[] bytes, String ext, String note, Charset charset) {
            this.bytes = bytes;
            this.ext = ext;
            this.note = note;
            file = new TextFile(bytes, charset);
            highlighter = Highlighter.create(ext, file);
            int max = 0;
            for (int i = 0; i < file.rows(); i++) {
                String s = file.row(i);
                int n = 0;
                for (int k = 0; k < s.length(); k++) n += s.charAt(k) == '\t' ? 4 : s.charAt(k) >= 0x1100 ? 2 : 1;
                max = Math.max(max, n);
            }
            widest = max;
        }
    }

    private final Data data;
    private final int[] colors;
    private final int gutter;
    private boolean wrap;
    private int found = -1;
    private String query = "";

    TextPane(MainActivity activity, Data data) {
        super(activity);
        this.data = data;
        boolean night = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        colors = night ? DARK : LIGHT;
        gutter = String.valueOf(data.file.lines()).length();
        wrap = Arrays.asList("", "txt", "md", "markdown", "log", "rst", "csv").contains(data.ext);
        applyWrap();
        info = data.file.lines() + (data.file.lines() == 1 ? " line, " : " lines, ") + data.file.charset.name() + data.note;
        list.setAdapter(adapter);
    }

    private void applyWrap() {
        cells = wrap ? 0 : data.widest + gutter + 3;
    }

    private static final class Row extends LinearLayout {
        final TextView number, text;

        Row(TextPane p) {
            super(p.activity);
            number = p.cell(p.activity);
            number.setGravity(Gravity.END);
            number.setTextColor(GUTTER_COLOR);
            text = p.cell(p.activity);
            addView(number, LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
            addView(text, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        }
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() {
            return data.file.rows();
        }

        @Override public Object getItem(int i) {
            return i;
        }

        @Override public long getItemId(int i) {
            return i;
        }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Row row = old != null ? (Row) old : new Row(TextPane.this);
            float cell = cellWidth;
            row.number.setTextSize(textSize);
            row.text.setTextSize(textSize);
            row.number.setWidth(Math.round((gutter + 0.5f) * cell));
            row.text.setPadding(Math.round(cell), 0, 0, 0);
            row.text.setHorizontallyScrolling(!wrap);
            int n = data.file.number(i);
            row.number.setText(n == 0 ? "" : String.valueOf(n));
            String s = data.file.row(i).replace("\t", "    ");
            if (data.highlighter == null) {
                row.text.setText(s);
            } else {
                SpannableString span = new SpannableString(s);
                data.highlighter.highlight(i, s, (from, to, type) ->
                        span.setSpan(new ForegroundColorSpan(colors[type]), from, to, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE));
                row.text.setText(span);
            }
            boolean hit = found >= 0 && data.file.rowAt(found) == i;
            row.setBackgroundColor(list.isItemChecked(i) ? 0x402f6fb0 : hit ? 0x60ffc400 : 0);
            return row;
        }
    };
    private float cellWidth = cellWidth();

    @Override void refresh() {
        cellWidth = cellWidth();
        adapter.notifyDataSetChanged();
        list.requestLayout();
    }

    @Override void copyRow(int row, StringBuilder out) {
        if (out.length() > 0 && data.file.number(row) != 0) out.append('\n');
        out.append(data.file.row(row));
    }

    @Override void menu(Menu menu) {
        SearchView search = new SearchView(activity.getActionBar().getThemedContext());
        search.setQueryHint("Find");
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextSubmit(String q) {
                find(q);
                return true;
            }

            @Override public boolean onQueryTextChange(String q) {
                return false;
            }
        });
        menu.add(0, R.id.find, 0, "Find").setIcon(android.R.drawable.ic_menu_search).setActionView(search)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
        menu.add(0, R.id.wrap, 0, "Wrap lines").setCheckable(true).setChecked(wrap);
        SubMenu enc = menu.addSubMenu("Encoding");
        for (String name : CHARSETS) {
            if (!Charset.isSupported(name)) continue;
            enc.add(R.id.encoding, 0, 0, name).setCheckable(true)
                    .setChecked(Charset.forName(name).equals(data.file.charset));
        }
    }

    /** Finds the next match; submitting the same text again moves on. */
    private void find(String q) {
        int from = q.equals(query) && found >= 0 ? found + 1 : data.file.start(list.getFirstVisiblePosition());
        query = q;
        found = data.file.find(q, from);
        adapter.notifyDataSetChanged();
        if (found < 0) {
            activity.toast("Not found");
        } else {
            int row = data.file.rowAt(found);
            if (row <= list.getFirstVisiblePosition() || row >= list.getLastVisiblePosition()) {
                // Posted because the refresh above would otherwise restore the old position.
                list.post(() -> list.setSelectionFromTop(row, view.getHeight() / 3));
            }
            if (!wrap) view.scrollTo(0, 0);
            int column = found - data.file.start(row);
            int x = (int) ((column + gutter) * cellWidth);
            if (!wrap && x > view.getWidth() * 0.8) view.scrollTo(x - view.getWidth() / 2, 0);
        }
    }

    @Override boolean onMenu(MenuItem item) {
        if (item.getItemId() == R.id.wrap) {
            wrap = !wrap;
            item.setChecked(wrap);
            applyWrap();
            view.scrollTo(0, 0);
            refresh();
            return true;
        }
        if (item.getGroupId() == R.id.encoding) {
            Charset c = Charset.forName(item.getTitle().toString());
            activity.load(() -> {
                Data d = new Data(data.bytes, data.ext, data.note, c);
                return () -> new TextPane(activity, d);
            });
            return true;
        }
        return false;
    }
}
