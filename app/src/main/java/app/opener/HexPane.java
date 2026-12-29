package app.opener;

import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

/** Fallback for unknown binary files. */
final class HexPane extends ListPane {
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final byte[] data;
    private final int width;

    HexPane(MainActivity activity, byte[] data, String note) {
        super(activity);
        this.data = data;
        width = activity.getResources().getConfiguration().screenWidthDp >= 600 ? 16 : 8;
        textSize = 12;
        cells = 10 + width * 4 + 2;
        info = data.length + " bytes" + note;
        list.setAdapter(adapter);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() {
            return (data.length + width - 1) / width;
        }

        @Override public Object getItem(int i) {
            return i;
        }

        @Override public long getItemId(int i) {
            return i;
        }

        @Override public View getView(int i, View old, ViewGroup parent) {
            TextView t = old != null ? (TextView) old : cell(activity);
            t.setTextSize(textSize);
            t.setText(row(i));
            t.setHorizontallyScrolling(true);
            t.setBackgroundColor(list.isItemChecked(i) ? 0x402f6fb0 : 0);
            return t;
        }
    };

    private String row(int i) {
        int at = i * width;
        StringBuilder b = new StringBuilder(cells);
        for (int s = 28; s >= 0; s -= 4) b.append(HEX[at >>> s & 15]);
        b.append("  ");
        for (int k = at; k < at + width; k++) {
            if (k < data.length) b.append(HEX[data[k] >> 4 & 15]).append(HEX[data[k] & 15]).append(' ');
            else b.append("   ");
        }
        b.append(' ');
        for (int k = at; k < Math.min(at + width, data.length); k++) {
            b.append(data[k] >= 32 && data[k] < 127 ? (char) data[k] : '.');
        }
        return b.toString();
    }

    @Override void copyRow(int row, StringBuilder out) {
        out.append(row(row)).append('\n');
    }

    @Override void refresh() {
        adapter.notifyDataSetChanged();
        list.requestLayout();
    }
}
