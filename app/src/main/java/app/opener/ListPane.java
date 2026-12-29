package app.opener;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.util.SparseBooleanArray;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.AbsListView;
import android.widget.HorizontalScrollView;
import android.widget.ListView;
import android.widget.TextView;

/** Shared parts of the text and hex views: a fast row list with pinch-to-resize, sideways scrolling and copying. */
abstract class ListPane extends Pane {
    final MainActivity activity;
    final ListView list;
    /** Text size in sp. */
    float textSize = 13;
    /** Width of the widest row in character cells; 0 wraps rows to the screen instead. */
    int cells;
    private final int textColor;

    ListPane(MainActivity activity) {
        this.activity = activity;
        TypedArray style = activity.obtainStyledAttributes(new int[] {android.R.attr.textColorPrimary});
        textColor = style.getColor(0, 0xff808080);
        style.recycle();
        HorizontalScrollView scroll = new HorizontalScrollView(activity) {
            private final ScaleGestureDetector pinch = new ScaleGestureDetector(getContext(),
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override public boolean onScale(ScaleGestureDetector d) {
                            textSize = Math.max(5, Math.min(40, textSize * d.getScaleFactor()));
                            refresh();
                            return true;
                        }
                    });

            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                pinch.onTouchEvent(e);
                return pinch.isInProgress() || super.dispatchTouchEvent(e);
            }

            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                post(list::requestLayout);
            }
        };
        list = new ListView(activity) {
            @Override protected void onMeasure(int w, int h) {
                int width = Math.max(scroll.getMeasuredWidth(), cells == 0 ? 0 : (int) (cells * cellWidth()) + 1);
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), h);
            }
        };
        list.setDivider(null);
        list.setFastScrollEnabled(true);
        scroll.addView(list);
        view = scroll;
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE_MODAL);
        list.setMultiChoiceModeListener(new AbsListView.MultiChoiceModeListener() {
            @Override public void onItemCheckedStateChanged(ActionMode m, int position, long id, boolean checked) {
                m.setTitle(String.valueOf(list.getCheckedItemCount()));
            }

            @Override public boolean onCreateActionMode(ActionMode m, Menu menu) {
                menu.add(0, R.id.copy, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                menu.add(0, R.id.select_all, 0, android.R.string.selectAll).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                return true;
            }

            @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) {
                return false;
            }

            @Override public boolean onActionItemClicked(ActionMode m, MenuItem item) {
                if (item.getItemId() == R.id.select_all) {
                    for (int i = 0; i < Math.min(list.getCount(), 20000); i++) list.setItemChecked(i, true);
                } else {
                    copy();
                    m.finish();
                }
                return true;
            }

            @Override public void onDestroyActionMode(ActionMode m) {}
        });
    }

    private void copy() {
        SparseBooleanArray checked = list.getCheckedItemPositions();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < checked.size(); i++) if (checked.valueAt(i)) copyRow(checked.keyAt(i), b);
        try {
            activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("text", b));
        } catch (RuntimeException e) {
            activity.toast("Too much text to copy at once");
        }
    }

    abstract void copyRow(int row, StringBuilder out);

    abstract void refresh();

    TextView cell(Context c) {
        TextView t = new TextView(c);
        t.setTypeface(Typeface.MONOSPACE);
        t.setIncludeFontPadding(false);
        t.setTextColor(textColor);
        return t;
    }

    float cellWidth() {
        TextView t = cell(activity);
        t.setTextSize(textSize);
        return t.getPaint().measureText("0");
    }
}
