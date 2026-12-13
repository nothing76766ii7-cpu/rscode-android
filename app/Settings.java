package dev.rscode.mobile;
import android.app.*;
import android.content.*;
import android.widget.*;
import android.text.*;
import android.view.*;
import java.util.*;

final class Settings {
  final Main host;
  final SharedPreferences p;
  Settings(Main h){host=h;p=h.getSharedPreferences("editor",0);}
  void show(){
    if(host.busy||!host.ready)return;
    String[] keys={"font","theme","cursor","minimap","tabs","search","files","git","terminal","lsp","ext","advanced"};
    String[] labels={"Font & zoom","Themes","Cursor & selection","Minimap","Tabs & dirty","Find & replace","Files & drafts","Git","Terminal","Language server","Extensions","Advanced"};
    AlertDialog.Builder b=new AlertDialog.Builder(host).setTitle("Settings");
    b.setItems(labels,(d,i)->{
      switch(i){
        case 0:font();break;
        case 1:themes();break;
        case 2:cursor();break;
        case 3:minimap();break;
        case 4:tabs();break;
        case 5:search();break;
        case 6:files();break;
        case 7:git();break;
        case 8:terminal();break;
        case 9:lsp();break;
        case 10:ext();break;
        case 11:advanced();break;
      }
    }).setNegativeButton("Close",null).show();
  }
  void font(){String[] sz={"12","13","14","15","16","18","20","22","24"};int cur=Math.max(0,Arrays.binarySearch(sz,String.valueOf(p.getInt("font",15))));new AlertDialog.Builder(host).setTitle("Font size").setSingleChoiceItems(sz,cur,(d,i)->{p.edit().putInt("font",Integer.parseInt(sz[i])).apply();host.workbench.apply();d.dismiss();}).show();}
  void themes(){String[] th={"Dark (default)","OLED black","Light","High contrast"};new AlertDialog.Builder(host).setTitle("Editor theme").setSingleChoiceItems(th,p.getInt("theme",0),(d,i)->{int[] bg={0xff10151d,0xff000000,0xffffffff,0xff1a1a2e};int[] fg={0xffdae3ee,0xffdae3ee,0xff222222,0xffe0e0e0};p.edit().putInt("theme",i).putInt("bg",bg[i]).putInt("fg",fg[i]).apply();host.workbench.apply();d.dismiss();}).show();}
  void cursor(){String[] cs={"Block","Underline","Bar"};new AlertDialog.Builder(host).setTitle("Cursor style").setSingleChoiceItems(cs,p.getInt("cursor",0),(d,i)->{p.edit().putInt("cursor",i).apply();d.dismiss();}).show();}
  void minimap(){new AlertDialog.Builder(host).setTitle("Minimap").setItems(new String[]{"Show on wide screens","Always show","Always hide","Use Canvas only"},(d,i)->{boolean[] on={p.getBoolean("map",true),true,false,p.getBoolean("map",true)};boolean[] canvas={false,false,false,true};p.edit().putBoolean("map",on[i]).putBoolean("map_canvas",canvas[i]).apply();host.workbench.overview.setVisibility(on[i]&&(!canvas[i]||true)?View.VISIBLE:View.GONE);d.dismiss();}).show();}
  void tabs(){String[] ts={"8 tabs (default)","12 tabs","4 tabs"};new AlertDialog.Builder(host).setTitle("Max tabs").setSingleChoiceItems(ts,p.getInt("tabs",0),(d,i)->{int[] lim={8,12,4};p.edit().putInt("tabs",i).apply();d.dismiss();}).show();}
  void search(){new AlertDialog.Builder(host).setTitle("Find defaults").setItems(new String[]{"Case sensitive off","Case sensitive on"},(d,i)->{p.edit().putBoolean("search_case",i==1).apply();d.dismiss();}).show();}
  void files(){new AlertDialog.Builder(host).setTitle("Files & drafts").setItems(new String[]{"Auto-save drafts (on pause)","Confirm before overwrite","Show line endings","Import VS Code settings"},(d,i)->{if(i==0)p.edit().putBoolean("autosave",!p.getBoolean("autosave",true)).apply();if(i==3)host.note("Not implemented");d.dismiss();}).show();}
  void git(){new AlertDialog.Builder(host).setTitle("Git").setItems(new String[]{"Author name","Author email","Sign commits (requires key)"},(d,i)->{EditText e=new EditText(host);e.setText(i==0?p.getString("git_name",""):p.getString("git_email",""));new AlertDialog.Builder(host).setTitle(i==0?"Author name":"Author email").setView(e).setPositiveButton("Save",(x,w)->p.edit().putString(i==0?"git_name":"git_email",e.getText().toString()).apply()).setNegativeButton("Cancel",null).show();}).show();}
  void terminal(){new AlertDialog.Builder(host).setTitle("Terminal").setItems(new String[]{"Font size 12","Font size 14","Font size 16","Clear scrollback on close"},(d,i)->{if(i<3){int[] sz={12,14,16};p.edit().putInt("term_font",sz[i]).apply();}else p.edit().putBoolean("term_clear",!p.getBoolean("term_clear",false)).apply();d.dismiss();}).show();}
  void lsp(){new AlertDialog.Builder(host).setTitle("Language server").setItems(new String[]{"Bundled JSON","Bundled CSS","External TCP port"},(d,i)->{if(i==2){EditText e=new EditText(host);e.setInputType(InputType.TYPE_CLASS_NUMBER);e.setText(String.valueOf(p.getInt("lsp_port",0)));new AlertDialog.Builder(host).setTitle("Default LSP port").setView(e).setPositiveButton("Save",(x,w)->{try{p.edit().putInt("lsp_port",Integer.parseInt(e.getText().toString())).apply();}catch(NumberFormatException ignored){}}).setNegativeButton("Cancel",null).show();}else{String[] langs={"json","css"};p.edit().putBoolean("lsp_bundled_"+langs[i],!p.getBoolean("lsp_bundled_"+langs[i],true)).apply();}d.dismiss();}).show();}
  void ext(){new AlertDialog.Builder(host).setTitle("Extensions").setItems(new String[]{"Allow VSIX import","Trusted publishers only","Clear all extensions"},(d,i)->{if(i==0)p.edit().putBoolean("ext_allow",!p.getBoolean("ext_allow",true)).apply();if(i==2){host.extensions.dispose();new Extensions(host,host::insert,host.workbench::colors);}d.dismiss();}).show();}
  void advanced(){new AlertDialog.Builder(host).setTitle("Advanced").setItems(new String[]{"Reset all settings","Log Rust calls","Enable GPU debug"},(d,i)->{if(i==0)p.edit().clear().apply();if(i==1)p.edit().putBoolean("log_rust",!p.getBoolean("log_rust",false)).apply();if(i==2)p.edit().putBoolean("gpu_debug",!p.getBoolean("gpu_debug",false)).apply();host.workbench.apply();d.dismiss();}).show();}
}
