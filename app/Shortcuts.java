package dev.rscode.mobile;
import android.app.*;
import android.widget.*;
import android.view.*;

final class Shortcuts {
  static void show(Activity a){
    String[][] data={{"Ctrl+P","Command palette"},{"Ctrl+N","New tab"},{"Ctrl+O","Open file"},{"Ctrl+S","Save"},{"Ctrl+W","Close tab"},{"Ctrl+F","Find"},{"Ctrl+G","Go to line"},{"Ctrl+Shift+F","Search in files"},{"Ctrl+`","Terminal"},{"Ctrl++ / -","Zoom"},{"Ctrl+Shift+P","Problems"},{"Ctrl+B","Git"},{"F1","Settings"},{"Alt+Left/Right","Switch tab"},{"Alt+Up/Down","Move line"}};
    LinearLayout root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);
    for(String[] row:data){LinearLayout r=new LinearLayout(a);r.setPadding(24,12,24,12);TextView k=new TextView(a);k.setText(row[0]);k.setTextColor(0xff70d9c9);k.setTypeface(android.graphics.Typeface.MONOSPACE);k.setTextSize(14);r.addView(k);TextView v=new TextView(a);v.setText(row[1]);v.setTextColor(0xffcbd7e5);v.setTextSize(14);r.addView(v,new LinearLayout.LayoutParams(0,-2,1));root.addView(r);}
    new AlertDialog.Builder(a).setTitle("Keyboard shortcuts").setView(root).setPositiveButton("Close",null).show();
  }
}
