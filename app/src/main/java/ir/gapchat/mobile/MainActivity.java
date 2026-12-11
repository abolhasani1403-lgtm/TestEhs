package ir.gapchat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final int PICK = 41, EXPORT = 42;
    private static final int BG=0xfff9faf9, TEAL=0xff245944, INK=0xff202622, MUTED=0xff465f59, WHITE=0xffffffff, USER=0xffedf5f0, SEND=0xff303033;
    private static final int MAX_FILE=5*1024*1024, MAX_TEXT=36000;
    private Typeface regular, bold;
    private LinearLayout root, transcript, fileBar;
    private ScrollView scroll;
    private EditText input;
    private Button keyButton, modelButton, fileButton, sendButton, newButton, historyButton;
    private TextView fileName, status;
    private SharedPreferences prefs;
    private Archive archive;
    private KeyVault vault;
    private JSONArray catalog;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private GapApi.Call call;
    private Future<?> pending;
    private String model, key="", attachment="", exportFile="";
    private Uri selected;
    private long chat;
    private MediaPlayer player;
    private String playing="";

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        CrashGuard.install(this);
        try { init(saved); } catch (Throwable t) { fatal(t); }
    }
    private void init(Bundle saved) {
        regular=loadFont("Vazirmatn-Regular.ttf", Typeface.create("sans-serif", Typeface.NORMAL));
        bold=loadFont("Vazirmatn-Bold.ttf", Typeface.create("sans-serif", Typeface.BOLD));
        prefs=getSharedPreferences("interface", MODE_PRIVATE);
        archive=new Archive(this);
        vault=new KeyVault(this);
        boolean keyFailed=false;
        try { key=vault.load(); } catch (Exception e) { keyFailed=true; }
        try (InputStream in=getAssets().open("gapgpt_models.json")) { catalog=new JSONArray(new String(GapApi.readLimited(in, 32768), StandardCharsets.UTF_8)); }
        catch (Exception e) { catalog=new JSONArray().put(GapApi.DEFAULT_MODEL); }
        model=prefs.getString("model", GapApi.DEFAULT_MODEL);
        chat=prefs.getLong("chat", 0);
        if (saved != null) {
            selected=saved.getParcelable("attachment_uri");
            attachment=saved.getString("attachment_name", "");
            exportFile=saved.getString("export_file", "");
        }
        build();
        if (saved != null) input.setText(saved.getString("draft", ""));
        render(null, "");
        controls();
        if (keyFailed) setStatus("کلید قبلی قابل بازیابی نیست؛ دوباره آن را وارد کنید.");
    }
    private Typeface loadFont(String name, Typeface fallback) {
        try { Typeface face=Typeface.createFromAsset(getAssets(), name); return face==null?fallback:face; }
        catch (Throwable t) { android.util.Log.w("GapGPT","font "+name+" unavailable",t); return fallback; }
    }
    private void fatal(Throwable t) {
        try {
            android.util.Log.e("GapGPT","startup failure",t);
            ScrollView view=new ScrollView(this);
            TextView text=new TextView(this);
            text.setTypeface(Typeface.MONOSPACE); text.setTextSize(11);
            text.setPadding(dp(12),dp(12),dp(12),dp(12));
            text.setText("برنامه هنگام شروع با خطا متوقف شد:\n\n"+describe(t));
            view.addView(text);
            setContentView(view);
        } catch (Throwable ignored) { }
    }
    private static String describe(Throwable t) {
        StringBuilder sb=new StringBuilder();
        sb.append(t.getClass().getName()).append(": ").append(t.getMessage()==null?"(بدون پیام)":t.getMessage()).append('\n');
        StackTraceElement[] trace=t.getStackTrace();
        for(int i=0;i<Math.min(trace.length,40);i++) sb.append("  at ").append(trace[i]).append('\n');
        Throwable cause=t.getCause();
        if(cause!=null) sb.append("\nCaused by: ").append(describe(cause));
        return sb.toString();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("draft", input.getText().toString());
        out.putString("attachment_name", attachment);
        out.putParcelable("attachment_uri", selected);
        out.putString("export_file", exportFile);
    }
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable fill(int color, int radius) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private LinearLayout column() { LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private TextView label(String s, int size, boolean strong) {
        TextView v=new TextView(this); v.setText(s); v.setTextColor(INK); v.setTextSize(size); v.setTypeface(strong?bold:regular);
        v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG); v.setGravity(Gravity.START); return v;
    }
    private Button button(String text, boolean primary, View.OnClickListener click) {
        Button b=new Button(this); b.setText(text); b.setAllCaps(false); b.setTypeface(bold); b.setTextSize(13);
        b.setTextColor(primary?WHITE:TEAL); b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(primary?0x40ffffff:0x24006759), fill(primary?SEND:USER,12), null));
        b.setPadding(dp(9),0,dp(9),0); b.setMinWidth(dp(48)); b.setMinimumWidth(dp(48)); b.setMinimumHeight(dp(46)); b.setOnClickListener(click);
        return b;
    }
    private void addButton(LinearLayout row, Button b) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(46)); p.setMarginStart(dp(4)); row.addView(b,p);
    }
    private void build() {
        root=column(); root.setBackgroundColor(BG); root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setFocusableInTouchMode(true);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom,insets.getInsets(WindowInsets.Type.ime()).bottom));
                return insets;
            });
        }
        LinearLayout header=column(); header.setPadding(dp(10),dp(7),dp(10),dp(7)); root.addView(header);
        LinearLayout top=row(); header.addView(top);
        TextView title=label("GapGPT",20,true); title.setTextDirection(View.TEXT_DIRECTION_LTR); top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        newButton=button("گفت‌وگوی تازه",false,v->newChat()); addButton(top,newButton);
        historyButton=button("تاریخچه",false,v->showHistory()); addButton(top,historyButton);
        LinearLayout choices=row(); choices.setPadding(0,dp(7),0,0); header.addView(choices);
        modelButton=button(model,false,v->chooseModel()); modelButton.setSingleLine(true); modelButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        choices.addView(modelButton,new LinearLayout.LayoutParams(0,dp(46),1));
        keyButton=button("کلید API",false,v->keyDialog()); addButton(choices,keyButton);

        scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(WHITE);
        transcript=column(); transcript.setPadding(dp(12),dp(7),dp(12),dp(9)); scroll.addView(transcript);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout compose=column(); compose.setPadding(dp(10),dp(4),dp(10),dp(8)); root.addView(compose);
        fileBar=row(); fileName=label("",13,false); fileName.setSingleLine(true); fileName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fileBar.addView(fileName,new LinearLayout.LayoutParams(0,-2,1)); addButton(fileBar,button("حذف پیوست",false,v->{clearFile(); controls();})); compose.addView(fileBar);
        status=label("",12,false); status.setTextColor(MUTED); status.setPadding(dp(4),dp(3),dp(4),dp(3)); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); compose.addView(status);
        LinearLayout editor=row(); editor.setGravity(Gravity.BOTTOM); compose.addView(editor);
        input=edit("پیام خود را بنویسید…",true); input.setBackground(fill(WHITE,16)); input.setPadding(dp(10),dp(9),dp(10),dp(9)); input.setMinHeight(dp(48));
        input.setMaxLines(5); input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24000)});
        editor.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        fileButton=button("پیوست",false,v->pickFile()); addButton(editor,fileButton);
        sendButton=button("ارسال",true,v->{if(call!=null) stop(); else send();}); addButton(editor,sendButton);
        setContentView(root);
        root.requestFocus();
        root.requestApplyInsets();
        // The window insets controller only exists once the decor view is created,
        // so it must be asked for after setContentView (some devices return null before that).
        if (Build.VERSION.SDK_INT >= 30) root.post(() -> applyLightBars(0));
    }
    private void applyLightBars(int attempt) {
        try {
            WindowInsetsController ctl=getWindow().getInsetsController();
            if (ctl==null) {
                if (attempt<3) root.postDelayed(() -> applyLightBars(attempt+1), 120);
                return;
            }
            ctl.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } catch (Throwable ignored) { }
    }
    private EditText edit(String hint, boolean multiline) {
        EditText e=new EditText(this); e.setTypeface(regular); e.setTextColor(INK); e.setTextSize(15); e.setHint(hint);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG); e.setGravity(Gravity.TOP | Gravity.START);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (multiline?InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
        return e;
    }
    private void setStatus(String message) { status.setText(message); status.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE); }
    private void controls() {
        boolean busy=call!=null;
        keyButton.setText(key.isEmpty()?"افزودن کلید":"کلید API");
        String kind=GapApi.kind(model==null?"":model);
        modelButton.setText((model==null?"":model) + (kind.equals("image")?"  ·  تصویر":kind.equals("audio")?"  ·  صوت":""));
        fileName.setText("پیوست: " + attachment);
        fileBar.setVisibility(selected==null?View.GONE:View.VISIBLE);
        for (View view:new View[]{keyButton,modelButton,newButton,historyButton,input,fileBar}) {
            view.setEnabled(!busy); view.setAlpha(busy?.65f:1f);
        }
        fileButton.setEnabled(!busy && GapApi.usesAttachments(model==null?"":model)); fileButton.setAlpha(fileButton.isEnabled()?1f:.55f);
        fileBar.getChildAt(1).setEnabled(!busy);
        sendButton.setText(busy?"توقف":"ارسال");
    }
    private void alert(String title,String message) { new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("باشه",null).show(); }
    private void keyDialog() {
        EditText field=edit("کلید GapGPT را وارد کنید",false);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTextDirection(View.TEXT_DIRECTION_LTR); field.setGravity(Gravity.LEFT);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2048)});
        LinearLayout body=column(); body.setPadding(dp(20),0,dp(20),0); body.addView(field);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("کلید سرویس GapGPT")
            .setMessage("کلید واردشده روی این گوشی رمزگذاری می‌شود. برای تغییر کلید، مقدار جدید را وارد کنید.")
            .setView(body).setNegativeButton("انصراف",null).setPositiveButton("ذخیره",null);
        if (!key.isEmpty()) builder.setNeutralButton("حذف کلید",(d,w)->{
            try { vault.save(""); key=""; controls(); setStatus("کلید حذف شد."); }
            catch (Exception e) { setStatus("حذف کلید ممکن نشد."); }
        });
        AlertDialog dialog=builder.create(); dialog.show(); dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=field.getText().toString().trim();
            if (value.isEmpty()) { field.setError("کلید را وارد کنید."); return; }
            try { vault.save(value); key=value; controls(); setStatus(""); dialog.dismiss(); }
            catch (IllegalArgumentException e) { field.setError("کلید معتبر نیست؛ فاصله یا نویسهٔ غیرلاتین ندارد."); }
            catch (Exception e) { field.setError("ذخیرهٔ امن کلید ممکن نیست."); }
        });
    }
    private void chooseModel() {
        LinearLayout body=column(); body.setPadding(dp(12),0,dp(12),0);
        EditText filter=edit("جست‌وجوی مدل…",false); body.addView(filter);
        ListView list=new ListView(this); body.addView(list,new LinearLayout.LayoutParams(-1,dp(300)));
        List<String> all=new ArrayList<>(); for(int i=0;i<catalog.length();i++) all.add(catalog.optString(i));
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,new ArrayList<>(all)); list.setAdapter(adapter);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("انتخاب مدل").setView(body).setNegativeButton("بستن",null).create();
        list.setOnItemClickListener((parent,view,index,id)->{
            selectModel(adapter.getItem(index)); dialog.dismiss();
        });
        filter.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int c,int f){} public void afterTextChanged(android.text.Editable e){}
            public void onTextChanged(CharSequence s,int a,int b,int c){
                String q=s.toString().trim().toLowerCase(Locale.ROOT); adapter.clear();
                for(String name:all) if(name.toLowerCase(Locale.ROOT).contains(q)) adapter.add(name);
            }
        });
        dialog.show();
    }
    private void selectModel(String name) {
        model=name; if(!GapApi.usesAttachments(model)) clearFile();
        prefs.edit().putString("model",model).apply(); controls();
    }
    private void newChat() { chat=0; prefs.edit().putLong("chat",0).apply(); input.setText(""); clearFile(); stopPlayer(); render(null,""); setStatus(""); controls(); }
    private void showHistory() { showHistory(false); }
    private void showHistory(boolean archived) {
        List<Archive.Chat> history=archive.chats(archived);
        String[] titles=new String[history.size()];
        for(int i=0;i<history.size();i++) {
            Archive.Chat item=history.get(i);
            titles[i]=(item.pinned?"سنجاق‌شده · ":"")+item.title+"\n"+item.model;
        }
        AlertDialog.Builder builder=new AlertDialog.Builder(this)
            .setTitle(archived?"گفت‌وگوهای آرشیوشده":"تاریخچهٔ گفت‌وگوها")
            .setNegativeButton("بستن",null)
            .setNeutralButton(archived?"تاریخچه":"آرشیو",(d,w)->showHistory(!archived));
        if(history.isEmpty()) {
            builder.setMessage(archived?"آرشیو خالی است.":"در این فهرست گفت‌وگویی نیست.").show();
            return;
        }
        AlertDialog dialog=builder.setItems(titles,(d,i)->{
            Archive.Chat chosen=history.get(i); chat=chosen.id; prefs.edit().putLong("chat",chat).apply();
            clearFile(); stopPlayer(); selectModel(chosen.model); input.setText(""); render(null,""); setStatus("");
        }).create();
        dialog.setOnShowListener(d->dialog.getListView().setOnItemLongClickListener((parent,view,index,id)->{
            dialog.dismiss(); historyActions(history.get(index)); return true;
        }));
        dialog.show();
    }
    private void historyActions(Archive.Chat item) {
        String[] actions={"تغییر نام",item.pinned?"برداشتن سنجاق":"سنجاق کردن",
            item.archived?"بازگرداندن به تاریخچه":"انتقال به آرشیو","حذف گفت‌وگو"};
        new AlertDialog.Builder(this).setTitle(item.title).setItems(actions,(d,which)->{
            if(which==0){
                EditText title=edit("نام گفت‌وگو",false); title.setText(item.title); title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
                new AlertDialog.Builder(this).setTitle("تغییر نام").setView(title).setNegativeButton("انصراف",null).setPositiveButton("ذخیره",(a,b)->{
                    String name=title.getText().toString().trim(); if(!name.isEmpty()) archive.rename(item.id,name); showHistory(item.archived);
                }).show();
            } else if(which==1){
                archive.setPinned(item.id,!item.pinned); showHistory(item.archived);
            } else if(which==2){
                archive.setArchived(item.id,!item.archived); showHistory(item.archived);
            } else new AlertDialog.Builder(this).setTitle("حذف گفت‌وگو؟").setMessage("این کار قابل بازگشت نیست.")
                .setNegativeButton("انصراف",null).setPositiveButton("حذف",(a,b)->{ archive.delete(item.id); if(chat==item.id) newChat(); else stopPlayer(); showHistory(item.archived); }).show();
        }).setNegativeButton("بستن",null).show();
    }
    private void clearFile() { selected=null; attachment=""; }
    private void pickFile() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","text/*","application/json","application/xml","application/octet-stream"});
        try { startActivityForResult(i,PICK); } catch(android.content.ActivityNotFoundException e){ setStatus("فایل‌گزین روی دستگاه موجود نیست."); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        if(request==PICK && "content".equals(uri.getScheme())){
            String name="پیوست";
            try (Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
                if(c!=null && c.moveToFirst()){
                    if(!c.isNull(0)) name=c.getString(0);
                    if(!c.isNull(1) && c.getLong(1)>MAX_FILE) { setStatus("حداکثر حجم پیوست ۵ مگابایت است."); return; }
                }
            } catch(RuntimeException ignored){}
            if(name.length()>140) name=name.substring(0,100)+"…"+name.substring(name.length()-35);
            String type;
            try { type=getContentResolver().getType(uri); }
            catch (RuntimeException e) { setStatus("فرمت پیوست مشخص نشد."); return; }
            if (!isImage(type) && !isText(type,name)) { setStatus("فقط تصویر یا فایل متنی (نه PDF و Word) قابل پیوست است."); return; }
            selected=uri; attachment=name; controls(); setStatus("");
        } else if(request==EXPORT && !exportFile.isEmpty()){
            File path=new File(archive.folder,exportFile); exportFile="";
            io.submit(()->{
                try(InputStream in=new FileInputStream(path); OutputStream out=getContentResolver().openOutputStream(uri,"w")){
                    if(out==null) throw new IOException("Output"); byte[] chunk=new byte[32768];
                    for(int n;(n=in.read(chunk))!=-1;) out.write(chunk,0,n);
                    runOnUiThread(()->{if(!isDestroyed()) setStatus("فایل ذخیره شد.");});
                } catch(Exception e){ runOnUiThread(()->{if(!isDestroyed()) setStatus("ذخیرهٔ فایل ممکن نشد.");}); }
            });
        }
    }
    private static boolean isImage(String type) { return type!=null && type.matches("image/(png|jpeg|webp|gif|bmp)"); }
    private static boolean isText(String type,String name){
        return (type!=null && (type.startsWith("text/")||type.equals("application/json")||type.equals("application/xml"))) ||
            name.toLowerCase(Locale.ROOT).matches(".*\\.(txt|md|csv|tsv|json|jsonl|xml|yaml|yml|log|py|html|css|java|js)");
    }
    private static final class AttachmentProblem extends IOException {}
    private void send() {
        if(key.isEmpty()){ keyDialog(); return; }
        String prompt=input.getText().toString().trim();
        final Uri uri=selected;
        final String name=attachment, useModel=model, useKey=key;
        final long id=chat;
        if(prompt.isEmpty() && uri==null){ setStatus("یک پیام بنویسید یا پیوستی انتخاب کنید."); return; }
        InputMethodManager keyboard=(InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(input.getWindowToken(),0); input.clearFocus();
        List<Archive.Turn> recent=archive.turns(id,12);
        GapApi.Call current=new GapApi.Call(); call=current; controls();
        render(prompt,name); setStatus("در انتظار پاسخ…");
        pending=io.submit(()->{
            GapApi.Reply reply;
            File media=null;
            try {
                String context=prompt, imageUrl=null;
                if(uri!=null){
                    try {
                        String type=getContentResolver().getType(uri);
                        if(isImage(type)) {
                            try (InputStream in=getContentResolver().openInputStream(uri)) {
                                if(in==null) throw new IOException();
                                byte[] image=GapApi.readLimited(in,MAX_FILE);
                                if(image.length==0) throw new IOException();
                                imageUrl="data:"+type+";base64,"+android.util.Base64.encodeToString(image,android.util.Base64.NO_WRAP);
                            }
                            if(context.isEmpty()) context="این تصویر را توضیح بده.";
                        } else {
                            try (InputStream in=getContentResolver().openInputStream(uri)) {
                                if(in==null) throw new IOException();
                                ByteArrayOutputStream buffer=new ByteArrayOutputStream(); byte[] block=new byte[4096];
                                while(buffer.size()<=MAX_TEXT){
                                    int n=in.read(block,0,Math.min(block.length,MAX_TEXT+1-buffer.size()));
                                    if(n<0) break; buffer.write(block,0,n); if(buffer.size()>MAX_TEXT) break;
                                }
                                byte[] bytes=buffer.toByteArray();
                                String text=new String(bytes,0,Math.min(bytes.length,MAX_TEXT),StandardCharsets.UTF_8);
                                if(text.trim().isEmpty() || text.indexOf('\0')>=0) throw new IOException();
                                context=(prompt.isEmpty()?"این فایل را خلاصه کن.":prompt)+"\n\nAttached file ("+name+"):\n"+text+(bytes.length>MAX_TEXT?"\n[Only the beginning of the file was provided.]":"");
                            }
                        }
                    } catch(Exception e){ throw new AttachmentProblem(); }
                }
                JSONArray messages=new JSONArray(); int chars=0; int start=recent.size();
                for(int i=recent.size()-1;i>=0;i--){
                    Archive.Turn t=recent.get(i); chars+=t.prompt.length()+t.text.length(); if(chars>72000) break; start=i;
                }
                for(int i=start;i<recent.size();i++){
                    Archive.Turn t=recent.get(i);
                    if(!t.prompt.trim().isEmpty() && !t.text.trim().isEmpty()){
                        messages.put(new JSONObject().put("role","user").put("content",t.prompt));
                        messages.put(new JSONObject().put("role","assistant").put("content",t.text));
                    }
                }
                reply=current.send(useKey,useModel,context,messages,imageUrl);
                if(reply.data!=null){
                    if(!archive.folder.isDirectory() && !archive.folder.mkdirs() && !archive.folder.isDirectory()) throw new IOException();
                    String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(reply.media);
                    if(reply.media.equals("audio/wav")) ext="wav";
                    media=new File(archive.folder,UUID.randomUUID().toString()+"."+(ext==null?"img":ext));
                    try (OutputStream out=new FileOutputStream(media)) { out.write(reply.data); }
                }
            } catch(Exception e){
                if(media!=null) media.delete();
                runOnUiThread(()->finishError(current,error(e))); return;
            }
            File saved=media;
            runOnUiThread(()->{
                if(isDestroyed() || call!=current){ if(saved!=null) saved.delete(); return; }
                try {
                    Archive.Turn turn=new Archive.Turn(prompt,name,reply.text,saved==null?"":saved.getName(),reply.media);
                    chat=archive.append(id,useModel,turn); prefs.edit().putLong("chat",chat).apply();
                } catch(Exception e){ if(saved!=null) saved.delete(); finishError(current,"پاسخ دریافت شد، اما ذخیره در گوشی ممکن نشد."); return; }
                call=null; pending=null; input.setText(""); clearFile(); controls(); render(null,""); setStatus("");
            });
        });
    }
    private void finishError(GapApi.Call current,String message){
        if(isDestroyed() || call!=current) return;
        call=null; pending=null; controls(); render(null,""); setStatus(message);
    }
    private void stop(){
        GapApi.Call previous=call; Future<?> task=pending;
        if(previous==null) return;
        if(task!=null) task.cancel(true);
        // Disconnect off the UI thread: some network implementations may block during cleanup.
        new Thread(previous::cancel,"gapgpt-cancel").start();
        finishError(previous,"درخواست متوقف شد. ممکن است سرویس قبلاً آن را پردازش کرده باشد.");
    }
    private String error(Exception e){
        if(e instanceof AttachmentProblem) return "پیوست خوانده نشد. فایل را دوباره انتخاب کنید و حجم یا فرمت آن را بررسی کنید.";
        if(e instanceof GapApi.HttpError){
            GapApi.HttpError http=(GapApi.HttpError)e;
            if(http.status==401 || http.status==403) return "کلید API یا دسترسی حساب پذیرفته نشد ("+http.status+").";
            if(http.status==402) return "اعتبار حساب کافی نیست (۴۰۲).";
            if(http.status==404 || http.missingModel()) return "مدل یا مسیر API در دسترس نیست. یک مدل دیگر انتخاب کنید ("+http.status+").";
            if(http.status==429) return "سرویس محدودیت تعداد درخواست اعمال کرده است (۴۲۹).";
            return "سرویس درخواست را نپذیرفت (HTTP "+http.status+").";
        }
        if(e instanceof java.net.SocketTimeoutException) return "زمان دریافت پاسخ تمام شد. دوباره امتحان کنید.";
        if(e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException || e instanceof javax.net.ssl.SSLException)
            return "اتصال امن به سرویس برقرار نشد. اینترنت و دسترسی به GapGPT را بررسی کنید.";
        return "پاسخ قابل دریافت یا پردازش نبود. اتصال اینترنت و مدل انتخاب‌شده را بررسی کنید.";
    }
    private void render(String pendingPrompt,String pendingAttachment){
        transcript.removeAllViews();
        List<Archive.Turn> turns;
        try { turns=archive.turns(chat,40); }
        catch (Throwable t) { turns=new ArrayList<>(); android.util.Log.w("GapGPT","history unavailable",t); }
        if(turns.size()==40){ TextView hint=label("۴۰ نوبت آخر این گفت‌وگو",12,false); transcript.addView(hint); }
        if(turns.isEmpty() && pendingPrompt==null){
            TextView welcome=label("چطور می‌توانم کمک کنم؟",23,true); welcome.setGravity(Gravity.CENTER); welcome.setPadding(dp(7),dp(42),dp(7),dp(8)); transcript.addView(welcome);
            TextView hint=label("مدل دلخواهتان را انتخاب کنید و پیام بنویسید.",14,false); hint.setGravity(Gravity.CENTER); hint.setTextColor(MUTED); transcript.addView(hint);
        }
        for(Archive.Turn t:turns){ bubble("شما",withAttachment(t.prompt,t.attachment),true,"",""); bubble("پاسخ",t.text,false,t.file,t.mime); }
        if(pendingPrompt!=null) bubble("شما",withAttachment(pendingPrompt,pendingAttachment),true,"","");
        scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
    }
    private String withAttachment(String body,String name){ return name.isEmpty()?body:body+(body.isEmpty()?"":"\n\n")+"پیوست: "+name; }
    private void bubble(String from,String text,boolean user,String file,String mime){
        LinearLayout card=column(); card.setBackground(fill(user?USER:WHITE,16)); card.setPadding(dp(12),dp(7),dp(12),dp(8));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.setMargins(user?dp(13):0,dp(4),user?0:dp(13),dp(5)); transcript.addView(card,lp);
        TextView name=label(from,12,true); name.setTextColor(TEAL); card.addView(name);
        if(!text.isEmpty()){
            TextView message=label(text,15,false); message.setTextIsSelectable(true); card.addView(message);
        }
        LinearLayout actions=row();
        if(!text.isEmpty()) addButton(actions,button("کپی",false,v->{
            ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("GapGPT",text));
            if(Build.VERSION.SDK_INT<33) Toast.makeText(this,"کپی شد",Toast.LENGTH_SHORT).show();
        }));
        if(!file.isEmpty()){
            File path=new File(archive.folder,file);
            if(mime.startsWith("image/")) {
                BitmapFactory.Options o=new BitmapFactory.Options(); o.inJustDecodeBounds=true; BitmapFactory.decodeFile(path.getPath(),o);
                o.inSampleSize=1; while(Math.max(o.outHeight,o.outWidth)/o.inSampleSize>480) o.inSampleSize*=2;
                o.inJustDecodeBounds=false; Bitmap b=BitmapFactory.decodeFile(path.getPath(),o);
                if(b!=null){ImageView picture=new ImageView(this); picture.setContentDescription("تصویر پاسخ مدل"); picture.setImageBitmap(b); picture.setScaleType(ImageView.ScaleType.FIT_CENTER); card.addView(picture,new LinearLayout.LayoutParams(-1,dp(185)));}
            }
            if(mime.startsWith("audio/")) addButton(actions,button("پخش / توقف",false,v->play(file)));
            addButton(actions,button("ذخیرهٔ فایل",false,v->export(file,mime)));
        }
        if(actions.getChildCount()>0){ actions.setPadding(0,dp(5),0,0); card.addView(actions); }
    }
    private void play(String file){
        if(playing.equals(file)){stopPlayer(); return;}
        stopPlayer();
        try {
            MediaPlayer p=new MediaPlayer(); player=p; playing=file;
            try(FileInputStream audio=new FileInputStream(new File(archive.folder,file))){p.setDataSource(audio.getFD());}
            p.setOnPreparedListener(m->{if(player==m) m.start();});
            p.setOnCompletionListener(m->{if(player==m) stopPlayer();});
            p.setOnErrorListener((m,w,e)->{if(player==m){stopPlayer(); setStatus("پخش فایل صوتی ممکن نیست.");} return true;});
            p.prepareAsync();
        } catch(Exception e){stopPlayer(); setStatus("پخش فایل صوتی ممکن نیست.");}
    }
    private void stopPlayer(){if(player!=null){player.release(); player=null;} playing="";}
    private void export(String file,String mime){
        exportFile=file;
        String ext=file.substring(file.lastIndexOf('.'));
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE,"GapGPT-"+System.currentTimeMillis()+ext);
        try{startActivityForResult(i,EXPORT);}catch(android.content.ActivityNotFoundException e){setStatus("فایل‌گزین روی دستگاه موجود نیست.");}
    }
    @Override protected void onStop(){ super.onStop(); stopPlayer(); }
    @Override protected void onDestroy(){
        if(pending!=null) pending.cancel(true);
        if(call!=null){GapApi.Call previous=call; call=null; new Thread(previous::cancel,"gapgpt-close").start();}
        io.shutdownNow(); stopPlayer(); archive.close(); super.onDestroy();
    }
}
