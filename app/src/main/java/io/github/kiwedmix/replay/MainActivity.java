package io.github.kiwedmix.replay;

import android.app.*;
import android.content.*;
import android.os.*;
import android.graphics.Typeface;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int EXPORT = 3, IMPORT = 4, PHOTO = 5, FONT = 6;
    private static final int BACKUP_LIMIT = 12 * 1024 * 1024;
    private static final String[] PROVIDERS={Models.DEMO,Models.GROQ,Models.ROUTER,Models.GEMINI,
            Models.NIM,Models.SILICON,Models.DEEPSEEK,Models.KIMI,Models.QWEN,Models.CHATGPT};
    private final ArrayList<Story> stories = new ArrayList<>();
    private final ArrayList<Story.Person> library = new ArrayList<>();
    private final ArrayList<Backlog.Setting> settingsLibrary=new ArrayList<>();
    private final ArrayList<Backlog.Folder> folders=new ArrayList<>();
    private final ArrayList<MemoryNote> notesLibrary=new ArrayList<>();
    private String openFolder="";
    private final Models models = new Models();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Vault vault;
    private ChatGPTSession chatGPT;
    private boolean chatGPTSigningIn;
    private Runnable apiGuideBack;
    private ReplayUi ui;
    private LinearLayout root, body;
    private ScrollView scroll;
    private EditText composer;
    private final List<EditText> fullStoryEditors=new ArrayList<>();
    private List<String> editorOriginal=List.of();
    private String interfaceLanguage="ru";
    private static final String[] LANGUAGE_CODES={"ru","en","de"};
    private static final String[] LANGUAGE_NAMES={"Русский","English","Deutsch"};
    String tr(String russian){return ReplayLocale.tr(interfaceLanguage,russian);}
    private String tf(String template,Object... args){return String.format(Locale.ROOT,tr(template),args);}
    String interfaceLanguage(){return interfaceLanguage;}
    private Story current;
    private File pendingExport;
    private Consumer<android.net.Uri> pendingPhoto;
    private LinearLayout nextActions, typing, chatPostActions;
    private View sendButton, storySettings;
    private boolean busy, damaged;
    private long generationLease;
    private String screen = "home";
    private int previousTab;
    private Typeface customReader;
    private Consumer<ReaderFont.Imported> onFontInstalled;

    @Override public void onCreate(Bundle state) {
        prefs = getSharedPreferences("replay", MODE_PRIVATE);
        setTheme(prefs.getBoolean("ui.monochrome",false)?R.style.Theme_Replay_Monochrome:R.style.Theme_Replay);
        super.onCreate(state);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::navigateBack);
        interfaceLanguage=ReplayLocale.normalize(prefs.getString("ui.language","ru"));
        ui = new ReplayUi(this, savedAppearance());
        customReader=ReaderFont.custom(ReaderFont.selectedFile(getFilesDir(),prefs));
        ui.readTypeface(typeface(ReaderFont.choice(prefs)));
        vault = new Vault(this,prefs);
        worker.execute(vault::migrateAll);
        chatGPT = ChatGPTAndroid.open(this);
        models.setChatGPTSession(chatGPT);
        try {
            JSONArray a = new JSONArray(prefs.getString("stories", "[]"));
            JSONArray b = new JSONArray(prefs.getString("library", "[]"));
            for (int i=0; i<a.length(); i++) stories.add(Story.read(a.getJSONObject(i)));
            for (int i=0; i<b.length(); i++) library.add(Story.Person.read(b.getJSONObject(i)));
            settingsLibrary.addAll(Backlog.readSettings(new JSONArray(prefs.getString("settingsLibrary","[]")))); folders.addAll(Backlog.readFolders(new JSONArray(prefs.getString("folders","[]"))));
            notesLibrary.addAll(MemoryNote.readNotes(new JSONArray(prefs.getString("notesLibrary","[]"))));
        } catch (Exception e) { damaged = true; }
        File staged = new File(getCacheDir(), "pending-share");
        // Restore only an actually in-flight document picker; remove orphaned plaintext cache exports.
        if (staged.isFile()) {
            if(state!=null && state.getBoolean("exportPending",false) &&
                    System.currentTimeMillis()-staged.lastModified()<3_600_000L)pendingExport=staged;
            else staged.delete();
        }
        String id = state == null ? "" : state.getString("story", "");
        Story saved = stories.stream().filter(s -> s.id.equals(id)).findFirst().orElse(null);
        if (saved != null && !damaged) chat(saved); else home();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        if (current != null) out.putString("story", current.id);
        out.putBoolean("exportPending",pendingExport!=null);
        super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy() {
        if(progress!=null) progress.dismiss();
        if(chatGPT!=null&&chatGPTSigningIn)chatGPT.cancelSignIn();
        finishGenerationLease();
        worker.shutdownNow(); super.onDestroy();
    }
    @Override public void onBackPressed() { navigateBack(); }
    private void navigateBack() {
        if (busy) { toast(tr("Дождись ответа.")); return; }
        if("apiGuide".equals(screen)&&apiGuideBack!=null){apiGuideBack.run();return;}
        if("storyEditor".equals(screen)&&current!=null){closeStoryEditor(current);return;}
        if("storyMemory".equals(screen)&&current!=null){chat(current);return;}
        if (!"home".equals(screen)) home(); else if(!openFolder.isEmpty()){openFolder="";home();} else finish();
    }
    private boolean store() {
        if (damaged) return false;
        JSONArray a = new JSONArray(), b = new JSONArray();
        stories.forEach(s -> a.put(s.json())); library.forEach(p -> b.put(p.json()));
        return prefs.edit().putString("stories", a.toString()).putString("library", b.toString()).putString("settingsLibrary",Backlog.settingsJson(settingsLibrary).toString()).putString("folders",Backlog.foldersJson(folders).toString()).putString("notesLibrary",MemoryNote.notesJson(notesLibrary).toString()).commit();
    }
    private int dp(int d) { return Math.round(d * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row(LinearLayout at) { LinearLayout l = new LinearLayout(this); at.addView(l); return l; }
    private void page(String id, String title) { page(id,title,null); }
    private void page(String id, String title,Runnable storyMenuAction) { page(id,title,storyMenuAction,savedAppearance()); }
    private void page(String id,String title,Runnable storyMenuAction,Appearance palette) {
        ui.appearance(palette);
        // Secure only the password-entry interval; ordinary story and layout screenshots remain available.
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        screen = id; apiGuideBack=null; composer = null; fullStoryEditors.clear();editorOriginal=List.of();current = null; onFontInstalled=null;
        nextActions = typing = chatPostActions = null; sendButton = storySettings = null;
        FrameLayout canvas = new FrameLayout(this);
        canvas.setBackground(ui.sceneBackground());
        root = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int max = Math.min(MeasureSpec.getSize(width), dp(680));
                super.onMeasure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY), height);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(ReplayUi.CARD_PADDING),dp(ReplayUi.ROW_GAP),dp(ReplayUi.CARD_PADDING),0);
        canvas.addView(root,new FrameLayout.LayoutParams(-1,-1,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        setContentView(canvas);
        LinearLayout bar = row(root); bar.setGravity(Gravity.CENTER_VERTICAL);
        ui.chrome(bar,true);bar.setPadding(dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.ROW_GAP),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.ROW_GAP));
        LinearLayout.LayoutParams headerLp=(LinearLayout.LayoutParams)bar.getLayoutParams();headerLp.bottomMargin=dp(ReplayUi.FIELD_GAP);bar.setLayoutParams(headerLp);
        boolean shelf=id.equals("home");

        TextView heading = new TextView(this);
        heading.setText(shelf ? tr("Личная библиотека") : title);
        ui.heading(heading,storyMenuAction==null?ReplayUi.Heading.SCREEN:ReplayUi.Heading.NAV);
        heading.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        heading.setTextColor(ReplayUi.TEXT);
        if (shelf) ui.accentText(heading);
        heading.setSingleLine(false);
        heading.setPadding(0,0,dp(ReplayUi.FIELD_GAP),0);
        if(shelf) {
            TextView mark=new TextView(this);
            mark.setText("Replay"); ui.heading(mark,ReplayUi.Heading.SCREEN);
            mark.setTextColor(ReplayUi.TEXT);
            mark.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            float needed=heading.getPaint().measureText(heading.getText().toString())
                    +mark.getPaint().measureText(mark.getText().toString())+dp(24);
            int available=Math.min(getResources().getDisplayMetrics().widthPixels,dp(680))-dp(2*(ReplayUi.CARD_PADDING+ReplayUi.CHROME_PADDING));
            if(needed>available) {
                bar.setOrientation(LinearLayout.VERTICAL);
                bar.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                bar.addView(mark,new LinearLayout.LayoutParams(-1,-2));
                bar.addView(heading,new LinearLayout.LayoutParams(-1,-2));
            } else {
                bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
                bar.addView(mark,new LinearLayout.LayoutParams(-2,-2));
            }
            ui.centerHeader(mark);
        } else {
            bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
            if(storyMenuAction!=null) storySettings=ui.icon(bar,ReplayUi.Glyph.STORY_SETTINGS,tr("Настройки новеллы"),storyMenuAction);
        }
        ui.centerHeader(heading);
        scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body = column(); body.setPadding(0,dp(4),0,dp(12)); scroll.addView(body);
    }
    private TextView label(LinearLayout at,String text) {
        TextView v=ui.text(at,text,ReplayUi.BODY_TEXT,ReplayUi.TEXT);
        v.setPadding(0,dp(5),0,dp(6)); return v;
    }
    private TextView note(LinearLayout at,String text) {
        TextView v=ui.text(at,text,ReplayUi.LABEL_TEXT,ReplayUi.MUTED);
        v.setPadding(0,dp(3),0,dp(8)); return v;
    }
    private Button button(LinearLayout at,String text,Runnable click) { return ui.button(at,text,click,false); }
    private EditText field(LinearLayout at,String name,String initial,boolean multi) {
        return field(at,name,initial,multi,name);
    }
    private EditText field(LinearLayout at,String name,String initial,boolean multi,String hint) {
        TextView caption=note(at,name);
        EditText v=new EditText(this);
        v.setId(View.generateViewId()); caption.setLabelFor(v.getId());
        v.setHint(hint); v.setText(initial);
        v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                |(multi?InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
        if(multi) { v.setMinLines(2); v.setGravity(Gravity.TOP); }
        else v.setSingleLine(true);
        ui.edit(v);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(ReplayUi.FIELD_GAP); at.addView(v,lp);
        return v;
    }
    private String val(EditText v) { return v.getText().toString().strip(); }
    private void toast(String text) { Toast.makeText(this,tr(text),Toast.LENGTH_LONG).show(); }
    private int dialogTheme(){return savedAppearance().monochrome()?R.style.ReplayDialog_Monochrome:R.style.ReplayDialog;}
    private AlertDialog.Builder dialogBuilder() { return new AlertDialog.Builder(this,dialogTheme()); }
    private void showCardDialog(AlertDialog dialog) {showCardDialog(dialog,false);}
    private void showCardDialog(AlertDialog dialog,boolean characterChooser) {
        dialog.show();
        Window window = dialog.getWindow();
        if(window!=null) {
            android.graphics.drawable.InsetDrawable background =
                    new android.graphics.drawable.InsetDrawable(characterChooser?ui.characterChooserSurface():ui.dialogSurface(),dp(12));
            window.setBackgroundDrawable(background);
            window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels-dp(16),dp(520)),-2);
        }
    }
    private record Action(String label,Runnable task,boolean primary) {}
    private void actionRow(LinearLayout at,Action... actions) {
        LinearLayout group=row(at);
        group.setPadding(0,dp(7),0,0);
        for(int i=0;i<actions.length;i++) {
            Action action=actions[i];
            Button button=ui.equalButton(group,action.label(),action.task(),action.primary());
            LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)button.getLayoutParams();
            lp.rightMargin=i==actions.length-1?0:dp(ReplayUi.ROW_GAP);
            button.setLayoutParams(lp);
        }
    }
    private void confirmCard(String title,String message,String action,Runnable accept) {
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,title,ReplayUi.Heading.NAV); note(form,message);
        AlertDialog d=dialogBuilder().setView(form).create();
        actionRow(form,new Action(tr("Отмена"),d::dismiss,false),new Action(action,()->{d.dismiss(); accept.run();},true));
        showCardDialog(d);
    }
    private void chooseCard(String title,String[] entries,java.util.function.IntConsumer choose) {
        chooseCard(title,entries,2,List.of(),choose);
    }
    private void chooseCard(String title,String[] entries,int columns,List<Story.Person> portraits,
                            java.util.function.IntConsumer choose) {
        chooseCard(title,entries,columns,portraits,-1,false,choose);
    }
    private void chooseCard(String title,String[] entries,int columns,List<Story.Person> portraits,
                            int activeIndex,boolean accentClose,java.util.function.IntConsumer choose) {
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,title,ReplayUi.Heading.NAV);
        ScrollView list=new ScrollView(this) {
            @Override protected void onMeasure(int w,int h) {
                int limit=Math.min(dp(370),getResources().getDisplayMetrics().heightPixels/2);
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        LinearLayout options=column();
        list.addView(options); form.addView(list,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog d=dialogBuilder().setView(form).create();
        for(int offset=0;offset<entries.length;offset+=columns) {
            LinearLayout cells=row(options);
            cells.setPadding(0,dp(7),0,0);
            for(int j=0;j<columns;j++) {
                int index=offset+j;
                View cell;
                if(index>=entries.length) {
                    cell=new Space(this); cells.addView(cell,new LinearLayout.LayoutParams(0,0,1));
                } else if(index<portraits.size()) {
                    Story.Person person=portraits.get(index);
                    cell=personTile(cells,person,index==activeIndex,()->{d.dismiss(); choose.accept(index);});
                } else {
                    cell=ui.equalButton(cells,entries[index],()->{d.dismiss(); choose.accept(index);},false);
                    if(tr("Настройки новеллы").equals(title)){
                        ReplayUi.Glyph[] glyphs={ReplayUi.Glyph.PROFILE,ReplayUi.Glyph.WORLD,ReplayUi.Glyph.DOC,ReplayUi.Glyph.DOC,ReplayUi.Glyph.DOWNLOAD,ReplayUi.Glyph.FOLDER,ReplayUi.Glyph.TRASH,ReplayUi.Glyph.PALETTE,ReplayUi.Glyph.PENCIL,ReplayUi.Glyph.NOTE,ReplayUi.Glyph.DOC};
                        if(index<glyphs.length)ui.actionGlyph((Button)cell,glyphs[index]);
                    }
                }
                LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)cell.getLayoutParams();
                lp.width=0; lp.weight=1; lp.rightMargin=j==columns-1?0:dp(ReplayUi.ROW_GAP); lp.bottomMargin=0;
                if(cell instanceof Button && (columns==1 || entries.length-offset==1)) lp.height=-2;
                cell.setLayoutParams(lp);
            }
        }
        ui.button(form,tr("Закрыть"),d::dismiss,accentClose); showCardDialog(d,!portraits.isEmpty());
    }
    private void nav(String selected) {
        String[] titles={tr("Новеллы"),tr("Персонажи"),tr("Библиотека сеттингов"),tr("Заметки"),tr("Настройки")};
        ReplayUi.Glyph[] glyphs={ReplayUi.Glyph.BOOK,ReplayUi.Glyph.PROFILE,ReplayUi.Glyph.WORLD,ReplayUi.Glyph.NOTE,ReplayUi.Glyph.COG};
        Runnable[] routes={this::home,this::people,this::settingLibrary,this::noteLibrary,this::settings};
        int tab=Arrays.asList(titles).indexOf(selected),from=previousTab;
        FrameLayout tray=ui.navTray();
        LinearLayout items=new LinearLayout(this);
        View slider=new View(this);
        ui.navSlider(slider);
        tray.addView(slider,new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.LEFT));
        tray.addView(items,new FrameLayout.LayoutParams(-1,-1));
        for(int i=0;i<titles.length;i++) {
            ImageButton icon=ui.icon(items,glyphs[i],titles[i],routes[i]);
            ui.navGlyph(icon,i==tab);
            icon.setSelected(i==tab);
            if(i==tab) icon.setStateDescription(tr("Открытый раздел"));
            icon.setLayoutParams(new LinearLayout.LayoutParams(0,-1,1));
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(52));
        lp.gravity=Gravity.CENTER_HORIZONTAL; lp.topMargin=dp(6); lp.bottomMargin=dp(8);
        root.addView(tray,lp);
        View active=items.getChildAt(tab);
        final boolean[] didSlide={false};
        tray.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l==or-ol && b-t==ob-ot) return;
            float target=active.getLeft()+(active.getWidth()-slider.getWidth())/2f;
            slider.animate().cancel(); slider.setTranslationY(dp(3));
            if(!didSlide[0] && from!=tab) {
                View initial=items.getChildAt(from);
                slider.setTranslationX(initial.getLeft()+(initial.getWidth()-slider.getWidth())/2f);
                slider.animate().translationX(target).setDuration(210)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            } else slider.setTranslationX(target);
            didSlide[0]=true;
        });
        previousTab=tab;
    }
    private void home() {
        page("home","Replay");
        if(damaged) { label(body,tr("Не удалось прочитать локальные данные. Запись отключена, чтобы не потерять файлы.")); return; }
        LinearLayout hero=ui.card(body,false); hero.setTag(R.id.appearance_role,"glassDeck"); hero.setBackground(ui.deck());
        hero.setGravity(Gravity.TOP);
        ui.title(hero,tr("Новая новелла"),ReplayUi.Heading.SCREEN);

        ui.button(hero,tr("К звёздам и безднам"),this::setup,true);
        String folderName=folders.stream().filter(f->f.id().equals(openFolder)).map(Backlog.Folder::name).findFirst().orElse("");
        if(!openFolder.isEmpty()&&folderName.isEmpty())openFolder="";
        LinearLayout shelfRow=row(body);shelfRow.setGravity(Gravity.CENTER_VERTICAL);
        if(!openFolder.isEmpty())ui.icon(shelfRow,ReplayUi.Glyph.BACK,tr("Назад к папкам"),()->{openFolder="";home();});
        TextView shelf=ui.title(shelfRow,openFolder.isEmpty()?tr("Мои новеллы"):folderName,ReplayUi.Heading.SCREEN);
        shelf.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));shelf.setPadding(0,dp(4),0,dp(ReplayUi.GAP));
        if(!openFolder.isEmpty()){String folderId=openFolder;ui.icon(shelfRow,ReplayUi.Glyph.PENCIL,tr("Переименовать папку"),()->renameFolder(folderId));}
        String resume=prefs.getString("ui.resume","");

        ArrayList<Story> ordered=new ArrayList<>();
        for(Story st:stories) if(st.folderId.equals(openFolder)||openFolder.isEmpty()&&folders.stream().noneMatch(f->f.id().equals(st.folderId))) ordered.add(st);
        for(int i=0;i<ordered.size();i++) if(ordered.get(i).id.equals(resume)) {
            ordered.add(0,ordered.remove(i)); break;
        }
        if(ordered.isEmpty()&&(openFolder.isEmpty()?folders.isEmpty():true))emptyState(tr("Здесь пока тихо."));
        ArrayList<java.util.function.Consumer<LinearLayout>> tiles=new ArrayList<>();
        for(int i=0;i<ordered.size();i++){Story story=ordered.get(i);boolean recent=i==0;tiles.add(row->storyCard(row,story,recent));}
        if(openFolder.isEmpty()){
            for(Backlog.Folder folder:folders)tiles.add(row->folderCard(row,folder));
            tiles.add(this::newFolderCard);
        }
        for(int i=0;i<tiles.size();i+=2){
            LinearLayout cards=row(body);cards.setPadding(0,0,0,dp(ReplayUi.GRID_GAP));tiles.get(i).accept(cards);
            cards.addView(new Space(this),new LinearLayout.LayoutParams(dp(ReplayUi.GRID_GAP),1));
            if(i+1<tiles.size())tiles.get(i+1).accept(cards);else cards.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1));
        }
        nav(tr("Новеллы"));
    }
    private void emptyState(String text) {
        TextView empty=note(body,text);
        empty.setPadding(dp(2),dp(13),0,dp(12));
    }
    private void newFolderCard(LinearLayout at){
        FrameLayout tile=ui.novelTile(at);tile.setContentDescription(tr("Новая папка"));tile.setFocusable(true);tile.setOnClickListener(v->newFolder());
        LinearLayout content=column();tile.addView(content,new FrameLayout.LayoutParams(-1,-1));
        TextView title=ui.title(content,tr("Новая папка"),ReplayUi.Heading.CARD);title.setGravity(Gravity.START);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
        ui.centeredFolderGlyph(tile,title,76);
    }
    private void folderCard(LinearLayout at,Backlog.Folder folder){
        FrameLayout tile=ui.novelTile(at);tile.setContentDescription(tf("Папка: %s",folder.name()));tile.setFocusable(true);
        Runnable open=()->{openFolder=folder.id();home();};tile.setOnClickListener(v->open.run());
        tile.setOnLongClickListener(v->{renameFolder(folder.id());return true;});
        LinearLayout content=column();tile.addView(content,new FrameLayout.LayoutParams(-1,-1));
        TextView title=ui.title(content,folder.name(),ReplayUi.Heading.CARD);title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);
        int count=(int)stories.stream().filter(st->st.folderId.equals(folder.id())).count();
        FrameLayout preview=new FrameLayout(this);content.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        if(count>0)ui.folderCount(preview,count);
        else{TextView empty=new TextView(this);empty.setText(tr("Пустая папка"));ui.resizeText(empty,ReplayUi.LABEL_TEXT);ui.staticColor(empty,ReplayUi.MUTED);empty.setGravity(Gravity.CENTER);preview.addView(empty,new FrameLayout.LayoutParams(-1,-1));}
        button(content,tr("Открыть папку"),open);
    }
    private void storyCard(LinearLayout at,Story s,boolean recent) {
        FrameLayout tile=ui.novelTile(at);
        if(s.accentHue!=null || s.accentBrightness!=null)tile.setBackground(ui.glassPreview(s.appearance(savedAppearance())));
        LinearLayout card=column(); tile.addView(card,new FrameLayout.LayoutParams(-1,-1));
        TextView title=ui.title(card,s.title,ReplayUi.Heading.CARD);
        title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
        String role=s.people.get(s.player).name();
        int turns=Math.max(0,s.turns.size()-1);
        TextView meta=ui.text(card,(s.era.isBlank()?role:s.era+" · "+role)+"\n"+tf("Ходов: %d",turns),12,ReplayUi.MUTED);
        meta.setMaxLines(2); meta.setEllipsize(TextUtils.TruncateAt.END);
        List<String> scenes=s.scenes();
        String preview=scenes.isEmpty()?"":StoryMarkup.parse(scenes.get(scenes.size()-1)).text().replaceAll("\\s+"," ").strip();
        TextView excerpt=new TextView(this) {
            @Override protected void onMeasure(int width,int height) {
                if(MeasureSpec.getMode(height)==MeasureSpec.EXACTLY) {
                    int lines=Math.max(1,(MeasureSpec.getSize(height)-getPaddingTop()-getPaddingBottom())/Math.max(1,getLineHeight()));
                    if(getMaxLines()!=lines) setMaxLines(lines);
                }
                super.onMeasure(width,height);
            }
        };
        ui.resizeText(excerpt,13); ui.staticColor(excerpt,ReplayUi.MUTED);
        excerpt.setText(preview); excerpt.setEllipsize(TextUtils.TruncateAt.END);
        excerpt.setIncludeFontPadding(false); excerpt.setPadding(0,dp(5),0,0);
        card.addView(excerpt,new LinearLayout.LayoutParams(-1,0,1));
        button(card,recent?tr("Продолжить"):tr("Открыть"),()->chat(s));

    }
    private void people() {
        page("people", tr("Персонажи"));
        ui.button(body, tr("Новый персонаж"), () -> personDialog(p -> {
            library.add(p);
            if (!store()) { library.remove(p); toast(tr("Не удалось сохранить персонажа.")); }
            people();
        }),true);
        if (library.isEmpty()) emptyState(tr("Пока нет персонажей."));
        for (int i=0; i<library.size(); i+=2) {
            LinearLayout cards=row(body);
            cards.setPadding(0,0,0,dp(ReplayUi.GRID_GAP));
            if(i==0) cards.setPadding(0,dp(9),0,dp(10));
            libraryTile(cards,i);
            cards.addView(new Space(this),new LinearLayout.LayoutParams(dp(ReplayUi.GRID_GAP),1));
            if(i+1<library.size()) libraryTile(cards,i+1);
            else cards.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1));
        }
        nav(tr("Персонажи"));
    }
    private void libraryTile(LinearLayout at,int index) {
        Story.Person p=library.get(index);
        FrameLayout tile=personTile(at,p,false,()->personDialog(tr("Карточка персонажа"),tr("Сохранить"),p,edited->{
            library.set(index,edited);
            if(!store()) { library.set(index,p); toast(tr("Карточка не сохранилась.")); }
            people();
        }));
        tile.setOnLongClickListener(v->{deleteFromLibrary(index,p); return true;});
    }
    private FrameLayout personTile(LinearLayout at,Story.Person person,boolean active,Runnable onClick) {
        FrameLayout tile=ui.novelTile(at);
        tile.setPadding(dp(ReplayUi.TILE_PADDING),dp(ReplayUi.TILE_PADDING),dp(ReplayUi.TILE_PADDING),dp(ReplayUi.TILE_PADDING));
        if(active) ui.activeOutline(tile,ReplayUi.CARD_RADIUS);
        LinearLayout content=column(); tile.addView(content,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout portrait=new FrameLayout(this);
        ui.fillAvatar(portrait,person,32);
        portrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        content.addView(portrait,new LinearLayout.LayoutParams(-1,0,1));
        TextView name=ui.title(content,person.name(),ReplayUi.Heading.CARD);
        name.setPadding(0,dp(5),0,0);
        name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
        if(active) ui.accentText(name);
        TextView job=ui.text(content,person.job(),13,ReplayUi.MUTED);
        job.setSingleLine(true); job.setEllipsize(TextUtils.TruncateAt.END);
        if(person.job().isBlank()) job.setVisibility(View.GONE);
        TextView age=ui.text(content,person.age().isBlank()?"":tf("Возраст: %s",person.age()),12,ReplayUi.MUTED);
        age.setSingleLine(true); age.setEllipsize(TextUtils.TruncateAt.END);
        if(person.age().isBlank()) age.setVisibility(View.GONE);
        tile.setContentDescription(String.join(", ",java.util.stream.Stream.of(person.name(),person.job(),person.age())
                .filter(value->!value.isBlank()).toArray(String[]::new)));
        tile.setFocusable(true); tile.setOnClickListener(v->onClick.run());
        if(active) { tile.setSelected(true); tile.setStateDescription(tr("Активный персонаж")); }
        return tile;
    }
    private void deleteFromLibrary(int index, Story.Person p) {
        confirmCard(tr("Удалить карточку?"), tr("Персонаж исчезнет из библиотеки. В уже созданных новеллах карточка останется."),
                tr("Удалить"),()->{
                    library.remove(index);
                    if (!store()) { library.add(index,p); toast(tr("Не удалось удалить карточку.")); }
                    people();
                });
    }
    private Spinner languagePicker(LinearLayout at,String label,String initial){
        TextView caption=note(at,label);Spinner choice=new Spinner(this);choice.setId(View.generateViewId());caption.setLabelFor(choice.getId());ui.spinner(choice);
        choice.setContentDescription(label);choice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,LANGUAGE_NAMES));
        choice.setSelection(Math.max(0,Arrays.asList(LANGUAGE_CODES).indexOf(Story.normalizeLanguage(initial))));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(ReplayUi.FIELD_GAP);at.addView(choice,lp);return choice;
    }
    private static String pickedLanguage(Spinner choice){int index=choice.getSelectedItemPosition();return index<0||index>=LANGUAGE_CODES.length?"ru":LANGUAGE_CODES[index];}
    private Switch formattingSwitch(LinearLayout at,boolean enabled){
        Switch choice=new Switch(this);choice.setText(tr("Форматирование текста"));choice.setTextColor(ReplayUi.TEXT);choice.setChecked(enabled);choice.setMinHeight(dp(48));at.addView(choice,new LinearLayout.LayoutParams(-1,-2));
        note(at,tr("Жирный и курсивный текст, заголовки и другие выделения. Отключение не удаляет разметку."));
        return choice;
    }
    private void personDialog(Consumer<Story.Person> accept) {
        personDialog(tr("Карточка персонажа"), tr("Добавить"), new Story.Person("","","","").withId(UUID.randomUUID().toString()), accept);
    }
    private void personDialog(String title,String submit,Story.Person initial,Consumer<Story.Person> accept) {
        LinearLayout form = column(); form.setPadding(dp(18),dp(13),dp(18),dp(15));
        ui.title(form,title,ReplayUi.Heading.NAV);
        LinearLayout photo=row(form); photo.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout picture=new FrameLayout(this) {
            @Override protected void onMeasure(int width,int height) {
                int size=MeasureSpec.getSize(width);
                super.onMeasure(MeasureSpec.makeMeasureSpec(size,MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(size,MeasureSpec.EXACTLY));
            }
        };
        LinearLayout.LayoutParams pictureParams=new LinearLayout.LayoutParams(0,-2,1);
        pictureParams.rightMargin=dp(12); photo.addView(picture,pictureParams);
        LinearLayout identity=column(); photo.addView(identity,new LinearLayout.LayoutParams(0,-2,1));
        EditText name=field(identity,tr("Имя"),initial.name(),false,tr("Например, Мира Вейл")),
                age=field(identity,tr("Возраст"),initial.age(),false,tr("Например, 29")),
                job=field(form,tr("Профессия"),initial.job(),false,tr("Например, архивист")),
                languages=field(form,tr("Языки персонажа"),String.join(", ",initial.languages()),false,tr("Например, русский, английский")),
                notes=field(form,tr("Описание"),initial.description(),true,tr("Вставь или напиши описание и характер"));
        notes.setMinLines(4);
        age.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        age.setFilters(new InputFilter[]{(source,start,end,dest,dstart,dend)->{
            for(int i=start;i<end;i++) if(source.charAt(i)<'0' || source.charAt(i)>'9')
                return dest.subSequence(dstart,dend);
            return null;
        }});
        age.setOnFocusChangeListener((v,focused)->{
            if(!focused && !Story.Person.canSaveAge(age.getText().toString(),initial.age()))
                age.setError(tr("Укажи целое число от 18 или оставь поле пустым"));
        });
        String[] avatar={initial.avatar()}, previousAnalysis={initial.traits()};
        java.util.function.Supplier<Story.Person> snapshot=()->new Story.Person(val(name),age.getText().toString().equals(initial.age())?initial.age():val(age),val(job),
                Story.Person.sourceDescription(notes.getText().toString(),previousAnalysis[0]),"",avatar[0],Story.Person.parseLanguages(val(languages))).withId(initial.id());
        Runnable preview=()->{
            ui.fillAvatar(picture,snapshot.get(),40);
            TextView mark=new TextView(this);
            mark.setText(avatar[0].isBlank()?"+":"✎"); mark.setGravity(Gravity.CENTER);
            mark.setTextColor(ReplayUi.TEXT); mark.setBackgroundColor(0xe0212121);
            FrameLayout.LayoutParams markSize=new FrameLayout.LayoutParams(dp(29),dp(27),Gravity.BOTTOM|Gravity.RIGHT);
            picture.addView(mark,markSize);
            picture.setContentDescription(avatar[0].isBlank()?tr("Добавить фото персонажа"):tr("Заменить фото персонажа"));
            picture.setTooltipText(avatar[0].isBlank()?tr("Нажми, чтобы добавить фото"):tr("Нажми, чтобы заменить; удерживай для удаления"));
        };
        ScrollView wrap = new ScrollView(this); wrap.addView(form);
        AlertDialog d = dialogBuilder().setView(wrap).create();
        picture.setFocusable(true);
        picture.setOnClickListener(v->{
            pendingPhoto=uri->run(tr("Готовлю аватарку…"),()->Avatar.fromPhoto(getContentResolver(),uri),value->{
                if(!d.isShowing()) return;
                avatar[0]=value; preview.run();
            });
            try { startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"),PHOTO); }
            catch(ActivityNotFoundException ex) {
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),PHOTO); }
                catch(ActivityNotFoundException unavailable) { pendingPhoto=null; toast(tr("Не удалось открыть выбор фото.")); }
            }
        });
        picture.setOnLongClickListener(v->{
            if(avatar[0].isBlank()) return false;
            PopupMenu actions=new PopupMenu(this,picture);
            actions.getMenu().add(tr("Убрать фото"));
            actions.setOnMenuItemClickListener(item->{avatar[0]=""; preview.run(); return true;});
            actions.show(); return true;
        });
        d.setOnDismissListener(ignored->pendingPhoto=null);
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count) {
                if(avatar[0].isBlank()) preview.run();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        preview.run();
        button(form,tr("Проанализировать текст"), () -> {
            Story.Person card=snapshot.get();
            if(card.notes().isBlank()) { notes.setError(tr("Вставь описание персонажа")); return; }
            Models.Settings config=active();
            if(config==null) return;
            run(tr("Анализирую персонажа…"),()->models.analyzeCard(config,card),parsed->{
                if(!d.isShowing()) return;
                if(val(name).isBlank() && !parsed.name().isBlank()) name.setText(parsed.name());
                if(val(age).isBlank() && Story.Person.isAdultAge(parsed.age())) age.setText(parsed.age());
                if(val(job).isBlank() && !parsed.job().isBlank()) job.setText(parsed.job());
                if(val(languages).isBlank()&&!parsed.languages().isEmpty())languages.setText(String.join(", ",parsed.languages()));
                previousAnalysis[0]=parsed.traits();
                notes.setText(Story.Person.mergeDescription(parsed.notes(),parsed.traits()));
                preview.run();
            });
        });
        actionRow(form,new Action(tr("Отмена"),d::dismiss,false),new Action(submit,()->{
            Story.Person card=snapshot.get();
            if(card.name().isBlank()) { name.setError(tr("Укажи имя")); return; }
            if(!Story.Person.canSaveAge(age.getText().toString(),initial.age())) {
                age.requestFocus(); age.setError(tr("Укажи целое число от 18 или оставь поле пустым")); return;
            }
            String text=notes.getText().toString();
            String analysis=card.notes().equals(text)?"":previousAnalysis[0];
            d.dismiss();
            accept.accept(new Story.Person(card.name(),card.age(),card.job(),card.notes(),analysis,card.avatar(),card.languages()).withId(initial.id()));
        },true));
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                |WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        showCardDialog(d);
    }
    private static final String[][] SETUP_EXAMPLES={
            {"Чужие письма","Карта приливов","Соль и пепел","Дом на краю ночи","Город под стеклом"},
            {"20-й век","конец XVIII века","1890-е годы","далёкое будущее","наши дни"},
            {"Северный порт, туман и закрытая гавань","Города движутся по соляной пустыне",
             "Империя, где письма идут назад во времени","Город без солнца под стеклянным куполом","Острова после великого потопа"},
            {"В бухте погас маяк. У двери лежал конверт.","На карте внезапно исчезла станция.",
             "Кто-то дважды постучал в запертую дверь.","Последняя лодка вернулась без команды.","На площади часы пробили тринадцать."}
    };
    private String example(int field,int seed) {
        return tf("Например, %s",tr(SETUP_EXAMPLES[field][Math.floorMod(seed+field,5)]));
    }
    private void setup() {
        page("setup", tr("Новая новелла"));
        ArrayList<Story.Person> cast = new ArrayList<>();
        int sample=new Random().nextInt(5);
        LinearLayout identity = ui.card(body,false);
        ui.eyebrow(identity,tr("01 / НАЗВАНИЕ"));
        EditText title=field(identity,tr("Название новеллы"),"",false,example(0,sample));
        Spinner storyLanguage=languagePicker(identity,tr("Язык новеллы"),"ru");Switch storyFormatting=formattingSwitch(identity,true);
        label(identity,tr("Длина ответа"));
        ResponseWordEditor wordRange=new ResponseWordEditor(identity,0,0);
        LinearLayout characters=ui.card(body,false);
        ui.eyebrow(characters,tr("02 / ПЕРСОНАЖИ"));
        note(characters,tr("Активный персонаж"));
        Spinner player=new Spinner(this); ui.spinner(player); characters.addView(player);
        HorizontalScrollView carousel=new HorizontalScrollView(this);
        carousel.setHorizontalScrollBarEnabled(false);
        LinearLayout tiles=new LinearLayout(this); tiles.setPadding(0,dp(9),0,dp(4));
        carousel.addView(tiles); characters.addView(carousel,new LinearLayout.LayoutParams(-1,-2));
        java.util.function.IntSupplier picked=()->player.getSelectedItemPosition()-1;
        class CastEditor {
            void refresh(int keep) {
                ArrayList<String> names=new ArrayList<>(); names.add(tr("Не выбран"));
                cast.forEach(p->names.add(p.name()));
                player.setAdapter(new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_dropdown_item,names));
                player.setSelection(keep>=0 && keep<cast.size()?keep+1:0);
                draw();
            }
            void draw() {
                int activeIndex=picked.getAsInt(), offset=carousel.getScrollX();
                tiles.removeAllViews();
                carousel.setVisibility(cast.isEmpty()?View.GONE:View.VISIBLE);
                for(int i=0;i<cast.size();i++) {
                    int index=i;
                    Story.Person p=cast.get(i);
                    LinearLayout tile=ui.card(tiles,activeIndex!=i);
                    LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)tile.getLayoutParams();
                    lp.width=dp(158); lp.rightMargin=dp(8); lp.bottomMargin=0; tile.setLayoutParams(lp);
                    tile.setPadding(dp(9),dp(8),dp(9),dp(8));
                    ui.avatar(tile,p,46);
                    TextView name=ui.title(tile,p.name(),ReplayUi.Heading.CARD);
                    name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
                    if(i==activeIndex) ui.eyebrow(tile,tr("АКТИВНЫЙ")); else note(tile,tr("В составе"));
                    Button edit=button(tile,tr("Редактировать"),()->personDialog(tr("Карточка в этой новелле"),tr("Сохранить"),p,changed->{
                        int keep=picked.getAsInt();
                        cast.set(index,changed); refresh(keep);
                    }));
                    edit.setContentDescription(tf("Редактировать карточку: %s",p.name()));
                    Button remove=button(tile,tr("Убрать"),()->confirmCard(tr("Убрать персонажа из новеллы?"),
                            tr("Карточка вне этой новеллы не изменится."),tr("Убрать"),()->{
                                int keep=picked.getAsInt();
                                cast.remove(index); refresh(keep==index?-1:keep>index?keep-1:keep);
                            }));
                    remove.setContentDescription(tf("Убрать персонажа: %s",p.name()));
                }
                carousel.post(()->carousel.scrollTo(offset,0));
            }
            void add(Story.Person p) {
                if(cast.stream().anyMatch(existing->existing.id().equals(p.id()))) { toast(tr("Эта карточка уже в составе.")); return; }
                int keep=picked.getAsInt();
                cast.add(p); refresh(cast.size()==1?0:keep);
            }
        }
        CastEditor editor=new CastEditor();
        player.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> list,View view,int n,long id) { editor.draw(); }
            @Override public void onNothingSelected(AdapterView<?> list) { editor.draw(); }
        });
        editor.refresh(-1);
        LinearLayout castActions=row(characters);
        castActions.setPadding(0,dp(7),0,0);
        ui.equalButton(castActions, tr("Создать нового персонажа"), () -> personDialog(p -> {
            editor.add(p);
            saveToLibraryPrompt(p);
        }),false);
        Button fromLibrary=ui.equalButton(castActions, tr("Выбрать из библиотеки"), () -> {
            if (library.isEmpty()) { toast(tr("В библиотеке ещё нет персонажей.")); return; }
            chooseCard(tr("Добавить из библиотеки"),library.stream().map(Story.Person::name).toArray(String[]::new),
                    2,library,i->editor.add(library.get(i)));
        },true);
        LinearLayout.LayoutParams libraryButton=(LinearLayout.LayoutParams)fromLibrary.getLayoutParams();
        libraryButton.rightMargin=0; fromLibrary.setLayoutParams(libraryButton);
        LinearLayout worldPanel=ui.card(body,false);
        ui.eyebrow(worldPanel,tr("03 / СЕТТИНГ"));
        EditText era=field(worldPanel,tr("Эпоха"),"",false,example(1,sample)),
                world=field(worldPanel,tr("Описание мира"),"",true,example(2,sample));
        String[] selectedSettingId={""};EditText[] budgetFields=new EditText[2];Switch[] budgetToggle=new Switch[1];
        worldTools(worldPanel,era,world,()->pickedLanguage(storyLanguage),id->selectedSettingId[0]=id);
        LinearLayout tonePanel=ui.card(body,false);ui.eyebrow(tonePanel,tr("04 / ТОН ИСТОРИИ"));
        ToneEditor tones=new ToneEditor(tonePanel,List.of(),false);
        LinearLayout openingPanel=ui.card(body,true);
        ui.eyebrow(openingPanel,tr("05 / ОТПРАВНАЯ ТОЧКА"));
        note(openingPanel,tr("Этот текст станет началом новеллы."));
        LinearLayout startField=column(); openingPanel.addView(startField,new LinearLayout.LayoutParams(-1,-2));
        EditText opening=field(startField,tr("Первый абзац или сцена"),"",true,example(3,sample));
        startField.removeView(opening);
        FrameLayout inputBubble=new FrameLayout(this);
        LinearLayout.LayoutParams bubbleParams=new LinearLayout.LayoutParams(-1,-2);
        bubbleParams.bottomMargin=dp(8); startField.addView(inputBubble,bubbleParams);
        inputBubble.addView(opening,new FrameLayout.LayoutParams(-1,-2));
        opening.setPaddingRelative(opening.getPaddingStart(),opening.getPaddingTop(),dp(54),opening.getPaddingBottom());
        opening.setMinimumHeight(dp(52));
        LinearLayout tool=new LinearLayout(this);
        FrameLayout.LayoutParams toolParams=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM|Gravity.END);
        toolParams.setMarginEnd(dp(2)); toolParams.bottomMargin=dp(2);
        inputBubble.addView(tool,toolParams);
        ui.icon(tool,ReplayUi.Glyph.WAND,tr("Помощь ИИ: отправная точка"),()->chooseCard(tr("Отправная точка"),new String[]{tr("Полный рандом"),tr("Улучшить текст")},i->{
            Models.Settings config=active(); if(config==null)return;
            String name=val(title),period=val(era),setting=val(world),draft=val(opening);
            List<Story.Person> snapshot=List.copyOf(cast);int p=picked.getAsInt();Story.Person active=p>=0&&p<snapshot.size()?snapshot.get(p):null;
            List<String> toneSnapshot=tones.values();String languageSnapshot=pickedLanguage(storyLanguage);boolean formatSnapshot=storyFormatting.isChecked();
            if(!name.isBlank()&&active!=null){
                Story draftStory=new Story(UUID.randomUUID().toString(),name,period,setting,"",snapshot,p);
                draftStory.settingId=selectedSettingId[0];draftStory.tones=toneSnapshot;draftStory.language=languageSnapshot;draftStory.formattingEnabled=formatSnapshot;
                draftStory.contextBudgetEnabled=budgetToggle[0].isChecked();
                if(!wordRange.configure(draftStory)||!configureBudget(draftStory,budgetFields[0],budgetFields[1]))return;
                draftStory.snapshotMemory(notesLibrary);
                runGeneration(config,tr("Готовлю отправную точку…"),()->i==0?models.generateOpening(config,draftStory):models.improveOpening(config,draftStory,draft),opening::setText);
            }else runGeneration(config,tr("Готовлю отправную точку…"),()->i==0?models.generateOpening(config,name,period,setting,snapshot,active,toneSnapshot,languageSnapshot,formatSnapshot):models.improveOpening(config,name,period,setting,snapshot,active,draft,toneSnapshot,languageSnapshot,formatSnapshot),opening::setText);
        }));
        LinearLayout accentPanel=ui.card(body,false);
        ui.eyebrow(accentPanel,tr("06 / ОФОРМЛЕНИЕ"));
        Double[] customAccent={null,null};
        TextView accentSummary=note(accentPanel,tr("Акцент из общих настроек"));
        button(accentPanel,tr("Настроить акцент новеллы"),()->accentEditor(customAccent[0],customAccent[1],(h,b)->{
            customAccent[0]=h;customAccent[1]=b;Appearance shared=savedAppearance();
            Appearance preview=new Appearance(shared.size(),h==null?shared.hue():(int)Math.round(h),b==null?shared.brightness():(int)Math.round(b),shared.monochrome());
            accentSummary.setText(h==null&&b==null?tr("Акцент из общих настроек"):tf("Оттенок %d° • Яркость %d%%",preview.hue(),preview.brightness()));
            accentPanel.setBackground(h==null&&b==null?ui.glassPreview(shared):ui.glassPreview(preview));return true;
        },()->{}));
        LinearLayout memoryPanel=ui.card(body,false);ui.eyebrow(memoryPanel,tr("07 / ПАМЯТЬ"));
        note(memoryPanel,tr("Связанные заметки из библиотеки будут добавлены автоматически."));
        Switch limitContext=contextBudgetSwitch(memoryPanel,true);budgetToggle[0]=limitContext;
        EditText contextLimit=field(memoryPanel,tr("Окно контекста"),"8192",false),replyReserve=field(memoryPanel,tr("Резерв ответа"),"1024",false);
        contextLimit.setRawInputType(InputType.TYPE_CLASS_NUMBER);replyReserve.setRawInputType(InputType.TYPE_CLASS_NUMBER);budgetFields[0]=contextLimit;budgetFields[1]=replyReserve;
        ui.button(body, tr("Создать историю"), () -> {
            if (val(title).isBlank()) { title.setError(tr("Укажи название")); return; }
            if (val(opening).isBlank()) { opening.setError(tr("Нужно начало новеллы")); return; }
            int pick = player.getSelectedItemPosition() - 1;
            if (pick < 0 || pick >= cast.size()) { toast(tr("Выбери активного персонажа.")); return; }
            Story s = new Story(UUID.randomUUID().toString(),val(title),val(era),val(world),"",cast,pick);s.contextBudgetEnabled=limitContext.isChecked();if(!wordRange.configure(s)||!configureBudget(s,contextLimit,replyReserve))return;
            s.folderId=openFolder;s.settingId=selectedSettingId[0];s.snapshotMemory(notesLibrary);s.tones=tones.values();s.language=pickedLanguage(storyLanguage);s.formattingEnabled=storyFormatting.isChecked();s.accentHue=customAccent[0];s.accentBrightness=customAccent[1];
            String post = opening.getText().toString(); if(Models.previewContext(s,post).overBudget()){toast(tr("Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные."));return;} Models.Settings c = active(); if(c == null) return;
            runGeneration(c,tr("Подбираю первые варианты…"), () -> models.opening(c,s,post), t -> {
                s.turns.add(t); stories.add(0,s);
                if (!store()) { stories.remove(s); toast(tr("История не сохранилась.")); return; }
                chat(s);
            });
        },true);
    }
    private final class ToneEditor {
        private final ArrayList<String> tags=new ArrayList<>();
        private final LinearLayout chips;
        private final HorizontalScrollView scroller;
        private final EditText input;
        private boolean changing;
        ToneEditor(LinearLayout at,List<String> initial){this(at,initial,true);}
        ToneEditor(LinearLayout at,List<String> initial,boolean heading) {
            tags.addAll(initial);
            if(heading)label(at,tr("Тон истории"));
            note(at,tr("Добавь любые метки, например: флафф, ангст, медленное развитие."));
            scroller=new HorizontalScrollView(MainActivity.this){
                @Override protected void onMeasure(int width,int height){
                    int viewport=MeasureSpec.getSize(width)-getPaddingLeft()-getPaddingRight();
                    if(viewport>0&&getChildCount()>0&&getChildAt(0) instanceof LinearLayout line){
                        for(int i=0;i<line.getChildCount();i++){LinearLayout chip=(LinearLayout)line.getChildAt(i);fitTag(chip,viewport);chip.forceLayout();}line.forceLayout();
                    }
                    super.onMeasure(width,height);
                }
            };
            scroller.setHorizontalScrollBarEnabled(false);
            chips=new LinearLayout(MainActivity.this);
            chips.setGravity(Gravity.CENTER_VERTICAL); scroller.addView(chips);

            LinearLayout.LayoutParams chipRow=new LinearLayout.LayoutParams(-1,-2);chipRow.bottomMargin=dp(ReplayUi.FIELD_GAP);
            at.addView(scroller,chipRow);
            LinearLayout inputRow=row(at);inputRow.setGravity(Gravity.CENTER_VERTICAL);
            input=new EditText(MainActivity.this);input.setSingleLine(true);input.setHint(tr("Добавить метку"));
            input.setContentDescription(tr("Новая метка тона"));
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            ui.edit(input);LinearLayout.LayoutParams inputParams=new LinearLayout.LayoutParams(0,dp(48),1);inputParams.rightMargin=dp(8);inputRow.addView(input,inputParams);
            ui.compactAccentIcon(inputRow,ReplayUi.Glyph.PLUS,tr("Добавить метку тона"),this::commitInput);
            input.setOnEditorActionListener((v,action,event)->{
                if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE || event!=null&&event.getKeyCode()==KeyEvent.KEYCODE_ENTER&&event.getAction()==KeyEvent.ACTION_DOWN){commitInput();return true;}return false;
            });
            input.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){}
                public void afterTextChanged(Editable e){
                    if(changing)return;String value=e.toString();int cut=Math.max(value.lastIndexOf(','),value.lastIndexOf(';'));
                    if(cut>=0){addLabels(value.substring(0,cut));changing=true;input.setText(value.substring(cut+1).stripLeading());input.setSelection(input.length());changing=false;draw();}
                }
            });
            draw();
        }
        private void addLabels(String value){for(String tag:parseTones(value))if(tags.stream().noneMatch(t->t.equalsIgnoreCase(tag)))tags.add(tag);}
        private void commitInput(){addLabels(input.getText().toString());changing=true;input.setText("");changing=false;draw();}
        private void fitTag(LinearLayout chip,int available){
            if(available<=0)available=Math.min(getResources().getDisplayMetrics().widthPixels,dp(680))-dp(64);
            TextView label=(TextView)chip.getChildAt(0);LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)chip.getLayoutParams();
            int natural=(int)Math.ceil(label.getPaint().measureText(label.getText().toString()))+label.getCompoundPaddingLeft()+label.getCompoundPaddingRight()+chip.getPaddingLeft()+chip.getPaddingRight()+dp(36);
            int limit=Math.max(dp(58),Math.min(dp(250),available-lp.leftMargin-lp.rightMargin));
            lp.width=Math.min(natural,limit);
        }
        private void draw(){
            chips.removeAllViews();
            scroller.setVisibility(tags.isEmpty()?View.GONE:View.VISIBLE);
            for(String tag:tags){
                LinearLayout chip=ui.bubble(chips,false);chip.setOrientation(LinearLayout.HORIZONTAL);chip.setGravity(Gravity.CENTER_VERTICAL);chip.setPadding(dp(10),0,dp(3),0);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(44));lp.rightMargin=dp(6);chip.setLayoutParams(lp);
                TextView text=ui.text(chip,tag,14,ReplayUi.TEXT);text.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));text.setSingleLine(true);text.setEllipsize(TextUtils.TruncateAt.END);
                TextView remove=ui.text(chip,"×",18,ReplayUi.TEXT);remove.setLayoutParams(new LinearLayout.LayoutParams(dp(36),-1));remove.setContentDescription(tf("Убрать метку: %s",tag));remove.setGravity(Gravity.CENTER);remove.setOnClickListener(v->{tags.remove(tag);draw();});
                fitTag(chip,((View)chips.getParent()).getWidth());
            }
        }
        List<String> values(){commitInput();return List.copyOf(tags);}
    }
    private static List<String> parseTones(String text){return Arrays.stream(text.split("[,;]")).map(String::strip).filter(v->!v.isBlank()).distinct().toList();}
    private void worldWand(LinearLayout at,EditText era,EditText world){worldWand(at,era,world,()->interfaceLanguage);}
    private void worldWand(LinearLayout at,EditText era,EditText world,java.util.function.Supplier<String> language){
        int index=at.indexOfChild(world);at.removeView(world);
        FrameLayout bubble=new FrameLayout(this);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(8);at.addView(bubble,index,params);
        bubble.addView(world,new FrameLayout.LayoutParams(-1,-2));world.setPaddingRelative(world.getPaddingStart(),world.getPaddingTop(),dp(54),world.getPaddingBottom());world.setMinimumHeight(dp(52));
        LinearLayout tool=new LinearLayout(this);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM|Gravity.END);lp.setMarginEnd(dp(2));lp.bottomMargin=dp(2);bubble.addView(tool,lp);
        ui.icon(tool,ReplayUi.Glyph.WAND,tr("Помощь ИИ: сеттинг"),()->chooseCard(tr("Сеттинг"),new String[]{tr("Полный рандом"),tr("Улучшить текст")},i->{
            Models.Settings c=active();if(c==null)return;String e=val(era),w=val(world),lang=language.get();
            runGeneration(c,tr("Готовлю мир…"),()->i==0?models.randomWorld(c,UUID.randomUUID().toString(),lang):models.expandWorld(c,e,w,lang),v->{era.setText(v.era());world.setText(v.notes());});
        }));
    }
    private void worldTools(LinearLayout at,EditText era,EditText world,java.util.function.Supplier<String> language,Consumer<String> selected){
        worldWand(at,era,world,language);
        LinearLayout tools=row(at);
        ui.equalButton(tools,tr("Из библиотеки"),()->{if(settingsLibrary.isEmpty()){toast(tr("Нет сохранённых сеттингов."));return;}
            chooseCard(tr("Выбрать сеттинг"),settingsLibrary.stream().map(Backlog.Setting::title).toArray(String[]::new),1,List.of(),i->{Backlog.Setting x=settingsLibrary.get(i);era.setText(x.era());world.setText(x.world());selected.accept(x.id());});},false);
        Button save=ui.equalButton(tools,tr("В библиотеку"),()->{String id=UUID.randomUUID().toString();settingEditor(new Backlog.Setting(id,val(era),val(era),val(world)),false,()->selected.accept(id));},false);
        save.setContentDescription(tr("Сохранить сеттинг в библиотеке"));LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)save.getLayoutParams();lp.rightMargin=0;save.setLayoutParams(lp);
    }
    private void settingLibrary(){
        page("settingsLibrary",tr("Библиотека сеттингов"));
        ui.settingLibraryButton(body,tr("Новый сеттинг"),()->settingEditor(new Backlog.Setting(UUID.randomUUID().toString(),"","",""),false,this::settingLibrary));
        if(settingsLibrary.isEmpty())emptyState(tr("Здесь пока нет сеттингов."));
        for(Backlog.Setting x:settingsLibrary){
            ReplayUi.SettingTile tile=ui.settingTile(body);tile.setContentDescription(tf("Сеттинг: %s",x.title()));LinearLayout item=tile;
            TextView title=ui.title(item,x.title(),ReplayUi.Heading.CARD);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
            TextView epoch=note(item,x.era());epoch.setSingleLine(true);epoch.setEllipsize(TextUtils.TruncateAt.END);
            TextView description=ui.text(item,x.world(),ReplayUi.LABEL_TEXT,ReplayUi.MUTED);description.setEllipsize(TextUtils.TruncateAt.END);description.setPadding(0,dp(ReplayUi.ROW_GAP),0,dp(ReplayUi.ROW_GAP));
            LinearLayout controls=row(item);ui.equalButton(controls,tr("Редактировать"),()->settingEditor(x,true,this::settingLibrary),false);
            Button remove=ui.equalButton(controls,tr("Удалить"),()->confirmCard(tr("Удалить сеттинг?"),tr("Новеллы останутся без изменений."),tr("Удалить"),()->{int i=settingsLibrary.indexOf(x);settingsLibrary.remove(x);if(!store()){settingsLibrary.add(i,x);toast(tr("Не сохранилось."));}settingLibrary();}),false);LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)remove.getLayoutParams();lp.rightMargin=0;remove.setLayoutParams(lp);tile.parts(title,epoch,description,controls);
        }
        nav(tr("Библиотека сеттингов"));
    }
    private void settingEditor(Backlog.Setting x,boolean existing,Runnable done){
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL));
        EditText name=field(form,tr("Название"),x.title(),false),era=field(form,tr("Эпоха"),x.era(),false),world=field(form,tr("Описание мира"),x.world(),true);worldWand(form,era,world);
        ScrollView panel=new ScrollView(this);panel.addView(form);AlertDialog d=dialogBuilder().setView(panel).create();
        actionRow(form,new Action(tr("Сохранить"),()->{if(val(name).isBlank()){name.setError(tr("Нужно название"));return;}Backlog.Setting changed=new Backlog.Setting(x.id(),val(name),val(era),val(world));int i=settingsLibrary.indexOf(x);if(existing&&i>=0)settingsLibrary.set(i,changed);else settingsLibrary.add(changed);if(!store()){if(existing&&i>=0)settingsLibrary.set(i,x);else settingsLibrary.remove(changed);toast(tr("Не сохранилось."));return;}d.dismiss();done.run();},true),new Action(tr("Отмена"),d::dismiss,false));showCardDialog(d);
    }
    private void editSetting(Story s){
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL));Spinner language=languagePicker(form,tr("Язык новеллы"),s.language);Switch formatting=formattingSwitch(form,s.formattingEnabled);EditText era=field(form,tr("Эпоха"),s.era,false),world=field(form,tr("Описание мира"),s.world,true);String[] selectedSettingId={s.settingId};worldTools(form,era,world,()->pickedLanguage(language),id->selectedSettingId[0]=id);LinearLayout tonePanel=ui.card(form,false);ToneEditor tones=new ToneEditor(tonePanel,s.tones);ScrollView panel=new ScrollView(this);panel.addView(form);
        AlertDialog d=dialogBuilder().setView(panel).create();actionRow(form,new Action(tr("Сохранить"),()->{String e=s.era,w=s.world,oldLanguage=s.language;boolean oldFormatting=s.formattingEnabled;List<String> t=s.tones;String oldSetting=s.settingId;List<MemoryNote> previousNotes=s.notes;s.settingId=selectedSettingId[0];s.snapshotMemory(notesLibrary);s.era=val(era);s.world=val(world);s.tones=tones.values();s.language=pickedLanguage(language);s.formattingEnabled=formatting.isChecked();if(!store()){s.settingId=oldSetting;s.notes=previousNotes;s.era=e;s.world=w;s.tones=t;s.language=oldLanguage;s.formattingEnabled=oldFormatting;toast(tr("Не сохранилось."));return;}d.dismiss();redrawAt(s);},true),new Action(tr("Отмена"),d::dismiss,false));showCardDialog(d);
    }
    // Notes are independent library records; story attachments are snapshots with stable IDs.
    private String noteKindLabel(String kind){
        if(MemoryNote.CRITICAL.equals(kind))return tr("Критическая");
        if(MemoryNote.PLOT.equals(kind))return tr("Сюжетная память");
        return tr("Обычная");
    }
    private Map<String,String> noteCharacters(Story scope){
        Map<String,String> result=new LinkedHashMap<>();
        for(Story.Person p:library)result.put(p.id(),p.name());
        for(Story story:stories)for(Story.Person p:story.people)result.putIfAbsent(p.id(),p.name());
        if(scope!=null)for(Story.Person p:scope.people)result.put(p.id(),p.name());
        return result;
    }
    private Map<String,String> noteSettings(){
        Map<String,String> result=new LinkedHashMap<>();
        for(Backlog.Setting x:settingsLibrary)result.put(x.id(),x.title());return result;
    }
    private Map<String,String> noteStories(){
        Map<String,String> result=new LinkedHashMap<>();for(Story x:stories)result.put(x.id,x.title);return result;
    }
    private String namedLinks(List<String> ids,Map<String,String> names){
        ArrayList<String> labels=new ArrayList<>();for(String id:ids)labels.add(names.getOrDefault(id,tr("Недоступная запись")));
        return String.join(", ",labels);
    }
    private String noteVisibility(MemoryNote note,Story scope){
        if(note.knownBy().isEmpty())return tr("Все персонажи");
        if(note.knownBy().contains("author"))return tr("Только автор");
        return namedLinks(note.knownBy(),noteCharacters(scope));
    }
    private void noteLibrary(){
        page("noteLibrary",tr("Заметки"));
        ui.settingLibraryButton(body,tr("Новая заметка"),()->noteEditor(null,null,n->saveLibraryNote(n),this::noteLibrary));
        note(body,tr("Связывай заметки с персонажами, сеттингами и новеллами. В новеллу попадает отдельная копия."));
        if(notesLibrary.isEmpty())emptyState(tr("Здесь пока нет заметок."));
        for(MemoryNote n:notesLibrary)noteCard(body,n,null);
        nav(tr("Заметки"));
    }
    private void noteCard(LinearLayout at,MemoryNote n,Story scope){
        LinearLayout card=ui.card(at,false);
        ui.eyebrow(card,noteKindLabel(n.kind()));if(!n.enabled())note(card,tr("Не включена в контекст"));
        ui.title(card,n.title(),ReplayUi.Heading.CARD);
        TextView excerpt=ui.text(card,n.text(),ReplayUi.LABEL_TEXT,ReplayUi.TEXT);excerpt.setMaxLines(5);excerpt.setEllipsize(TextUtils.TruncateAt.END);
        if(!n.tags().isEmpty())note(card,String.join(" · ",n.tags()));
        note(card,tr("Кому известно")+": "+noteVisibility(n,scope));
        if(!n.personIds().isEmpty())note(card,tr("Персонажи")+": "+namedLinks(n.personIds(),noteCharacters(scope)));
        if(!n.settingIds().isEmpty())note(card,tr("Библиотека сеттингов")+": "+namedLinks(n.settingIds(),noteSettings()));
        if(!n.storyIds().isEmpty())note(card,tr("Новеллы")+": "+namedLinks(n.storyIds(),noteStories()));
        if(scope!=null&&MemoryNote.PLOT.equals(n.kind()))note(card,tf("Сюжет к посту %d",n.atTurn()));
        Runnable done=scope==null?this::noteLibrary:()->storyMemory(scope);
        if(scope!=null){
            Switch enabled=new Switch(this);enabled.setText(tr("Включать в контекст"));enabled.setTextColor(ReplayUi.TEXT);enabled.setChecked(n.enabled());card.addView(enabled,new LinearLayout.LayoutParams(-1,-2));
            enabled.setOnCheckedChangeListener((v,on)->{
                if(saveStoryNote(scope,n.withEnabled(on)))storyMemory(scope);
                else{enabled.setOnCheckedChangeListener(null);enabled.setChecked(n.enabled());}
            });
        }
        actionRow(card,new Action(tr("Редактировать"),()->noteEditor(scope,n,x->scope==null?saveLibraryNote(x):saveStoryNote(scope,x),done),true),
                new Action(tr("Удалить"),()->confirmCard(tr("Удалить заметку?"),scope==null?tr("Копии заметки в новеллах останутся."):tr("Библиотека и другие новеллы не изменятся."),tr("Удалить"),()->{
                    boolean saved;
                    if(scope==null){ArrayList<MemoryNote> next=new ArrayList<>(notesLibrary);next.removeIf(x->x.id().equals(n.id()));saved=replaceNoteLibrary(next);}
                    else{ArrayList<MemoryNote> next=new ArrayList<>(scope.notes);next.removeIf(x->x.id().equals(n.id()));saved=replaceStoryNotes(scope,next);}
                    if(saved)done.run();
                }),false));
    }
    private boolean saveLibraryNote(MemoryNote note){
        ArrayList<MemoryNote> next=new ArrayList<>(notesLibrary);putNote(next,note);return replaceNoteLibrary(next);
    }
    private static void putNote(List<MemoryNote> notes,MemoryNote note){
        for(int i=0;i<notes.size();i++)if(notes.get(i).id().equals(note.id())){notes.set(i,note);return;}notes.add(note);
    }
    private boolean saveStoryNote(Story s,MemoryNote note){
        ArrayList<MemoryNote> next=new ArrayList<>(s.notes);putNote(next,note);return replaceStoryNotes(s,next);
    }
    private void restorePreference(String key,String old,SharedPreferences.Editor edit){if(old==null)edit.remove(key);else edit.putString(key,old);}
    private boolean replaceStoryNotes(Story story,List<MemoryNote> next){
        List<MemoryNote> previous=story.notes;String saved=prefs.getString("stories",null);story.notes=List.copyOf(next);
        if(store())return true;story.notes=previous;SharedPreferences.Editor edit=prefs.edit();restorePreference("stories",saved,edit);edit.commit();toast(tr("Заметка не сохранилась."));return false;
    }
    private boolean replaceNoteLibrary(List<MemoryNote> next){
        List<MemoryNote> previous=List.copyOf(notesLibrary);Map<Story,List<MemoryNote>> snapshots=new IdentityHashMap<>();
        String savedNotes=prefs.getString("notesLibrary",null),savedStories=prefs.getString("stories",null);
        for(Story s:stories)snapshots.put(s,s.notes);
        notesLibrary.clear();notesLibrary.addAll(next);
        // New notes, or notes newly linked to a different scope, can attach to that scope;
        // ordinary library edits must never overwrite or re-add a removed local copy.
        List<MemoryNote> newLinks=next.stream().filter(n->previous.stream().noneMatch(p->p.id().equals(n.id())&&p.personIds().equals(n.personIds())&&p.settingIds().equals(n.settingIds())&&p.storyIds().equals(n.storyIds()))).toList();
        if(!newLinks.isEmpty())for(Story s:stories)s.snapshotMemory(newLinks);
        if(store())return true;
        notesLibrary.clear();notesLibrary.addAll(previous);snapshots.forEach((s,notes)->s.notes=notes);
        SharedPreferences.Editor edit=prefs.edit();restorePreference("stories",savedStories,edit);restorePreference("notesLibrary",savedNotes,edit);edit.commit();
        toast(tr("Заметка не сохранилась."));return false;
    }
    private final class NoteLinks {
        private final LinkedHashMap<String,CheckBox> choices=new LinkedHashMap<>();
        final LinearLayout box;
        NoteLinks(LinearLayout at,String heading,Map<String,String> names,List<String> selected){
            box=column();at.addView(box,new LinearLayout.LayoutParams(-1,-2));label(box,heading);
            Map<String,String> all=new LinkedHashMap<>(names);
            for(String id:selected)if(!id.equals("author"))all.putIfAbsent(id,tr("Недоступная запись"));
            if(all.isEmpty())note(box,tr("Нет подходящих записей."));
            all.forEach((id,name)->{
                CheckBox view=new CheckBox(MainActivity.this);view.setText(name);view.setTextColor(ReplayUi.TEXT);view.setChecked(selected.contains(id));
                view.setContentDescription(heading+": "+name);box.addView(view,new LinearLayout.LayoutParams(-1,-2));choices.put(id,view);
            });
        }
        List<String> values(){return choices.entrySet().stream().filter(x->x.getValue().isChecked()).map(Map.Entry::getKey).toList();}
    }
    private Spinner noteSpinner(LinearLayout at,String heading,String[] labels,int initial){
        TextView title=note(at,heading);Spinner spinner=new Spinner(this);spinner.setId(View.generateViewId());title.setLabelFor(spinner.getId());ui.spinner(spinner);
        spinner.setContentDescription(heading);spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        spinner.setSelection(initial);at.addView(spinner,new LinearLayout.LayoutParams(-1,-2));return spinner;
    }
    private void noteEditor(Story scope,MemoryNote old,java.util.function.Predicate<MemoryNote> save,Runnable done){
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,old==null?tr("Новая заметка"):tr("Редактировать заметку"),ReplayUi.Heading.NAV);
        EditText title=field(form,tr("Название"),old==null?"":old.title(),false);
        EditText content=field(form,tr("Текст заметки"),old==null?"":old.text(),true);content.setMinLines(4);
        EditText tags=field(form,tr("Метки заметки"),old==null?"":String.join(", ",old.tags()),false,tr("Через запятую"));
        String[] kinds={MemoryNote.ORDINARY,MemoryNote.CRITICAL,MemoryNote.PLOT};
        int selectedKind=old==null?0:Math.max(0,Arrays.asList(kinds).indexOf(old.kind()));
        Spinner kind=noteSpinner(form,tr("Тип заметки"),new String[]{tr("Обычная"),tr("Критическая"),tr("Сюжетная память")},selectedKind);
        note(form,tr("Критические заметки обязательны для контекста. Сюжетная память описывает уже произошедшие события."));
        NoteLinks people=new NoteLinks(form,tr("Связанные персонажи"),noteCharacters(scope),old==null?List.of():old.personIds());
        NoteLinks settings=new NoteLinks(form,tr("Связанные сеттинги"),noteSettings(),old==null?List.of():old.settingIds());
        NoteLinks stories=new NoteLinks(form,tr("Связанные новеллы"),noteStories(),old==null&&scope!=null?List.of(scope.id):old==null?List.of():old.storyIds());
        List<String> known=old==null?List.of():old.knownBy();int visibility=known.isEmpty()?0:known.contains("author")?1:2;
        Spinner knowledge=noteSpinner(form,tr("Кому известно"),new String[]{tr("Все персонажи"),tr("Только автор"),tr("Выбранные персонажи")},visibility);
        NoteLinks audience=new NoteLinks(form,tr("Знающие персонажи"),noteCharacters(scope),visibility==2?known:List.of());
        audience.box.setVisibility(visibility==2?View.VISIBLE:View.GONE);
        knowledge.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> v,View row,int position,long id){audience.box.setVisibility(position==2?View.VISIBLE:View.GONE);}
            @Override public void onNothingSelected(AdapterView<?> v){audience.box.setVisibility(View.GONE);}
        });
        Switch enabled=new Switch(this);enabled.setText(tr("Включать в контекст"));enabled.setTextColor(ReplayUi.TEXT);enabled.setChecked(old==null||old.enabled());form.addView(enabled,new LinearLayout.LayoutParams(-1,-2));
        if(scope!=null)note(form,tr("Изменения действуют только в этой новелле."));
        ScrollView panel=new ScrollView(this);panel.addView(form);AlertDialog dialog=dialogBuilder().setView(panel).create();
        actionRow(form,new Action(tr("Отмена"),dialog::dismiss,false),new Action(tr("Сохранить"),()->{
            if(val(title).isBlank()){title.setError(tr("Нужно название"));title.requestFocus();return;}
            if(val(content).isBlank()){content.setError(tr("Нужен текст"));content.requestFocus();return;}
            List<String> know=knowledge.getSelectedItemPosition()==0?List.of():knowledge.getSelectedItemPosition()==1?List.of("author"):audience.values();
            if(knowledge.getSelectedItemPosition()==2&&know.isEmpty()){toast(tr("Выбери хотя бы одного знающего персонажа."));return;}
            String selected=kinds[kind.getSelectedItemPosition()];
            int anchor=MemoryNote.PLOT.equals(selected)&&scope!=null?(old!=null&&MemoryNote.PLOT.equals(old.kind())?old.atTurn():scope.turns.size()):0;
            try{
                MemoryNote n=new MemoryNote(old==null?UUID.randomUUID().toString():old.id(),val(title),val(content),parseTones(val(tags)),selected,people.values(),settings.values(),stories.values(),know,enabled.isChecked(),anchor);
                if(save.test(n)){dialog.dismiss();done.run();}
            }catch(IllegalArgumentException ex){toast(tr("Проверь данные заметки."));}
        },true));showCardDialog(dialog);
    }
    private void storyMemory(Story s){
        page("storyMemory",tr("Память новеллы"),null,s.appearance(savedAppearance()));current=s;
        LinearLayout budget=ui.card(body,false);ui.title(budget,tr("Окно контекста"),ReplayUi.Heading.CARD);
        Switch limitContext=contextBudgetSwitch(budget,s.contextBudgetEnabled);
        limitContext.setOnCheckedChangeListener((view,enabled)->{
            if(busy){limitContext.setChecked(s.contextBudgetEnabled);return;}
            if(enabled==s.contextBudgetEnabled)return;
            boolean previous=s.contextBudgetEnabled;String stored=prefs.getString("stories",null);
            s.contextBudgetEnabled=enabled;
            if(!store()){
                s.contextBudgetEnabled=previous;SharedPreferences.Editor rollback=prefs.edit();
                if(stored==null)rollback.remove("stories");else rollback.putString("stories",stored);
                rollback.commit();toast(tr("Не сохранилось."));
            }
            storyMemory(s);
        });
        if(s.contextBudgetEnabled)note(budget,tf("Бюджет: %d токенов, резерв ответа: %d",s.contextWindow,s.outputReserve));
        else note(budget,tf("Полная история. Резерв ответа: %d токенов.",s.outputReserve));
        note(budget,tr("Подсчёт токенов приблизительный и зависит от выбранной модели. Полная проза останется на устройстве."));
        if(Models.previewContext(s,s.draft).overBudget()){TextView warning=label(budget,tr("Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные."));ui.staticColor(warning,0xffffb19f);}
        actionRow(budget,new Action(tr("Предпросмотр контекста"),()->memoryPreview(s),true),new Action(tr("Настроить бюджет"),()->memoryBudget(s),false));
        LinearLayout summary=ui.card(body,true);ui.title(summary,tr("Сюжетная память"),ReplayUi.Heading.CARD);
        note(summary,tr("Предложение создаётся только по нажатию. Перед применением его можно проверить и отредактировать."));
        ui.button(summary,tr("Предложить обновление сюжетной памяти"),()->suggestPlotMemory(s),true);
        if(s.turns.size()>4&&s.notes.stream().noneMatch(n->n.enabled()&&MemoryNote.PLOT.equals(n.kind())))note(summary,tr("Можно сохранить краткое описание последних событий, чтобы освободить контекст."));
        actionRow(body,new Action(tr("Новая заметка"),()->noteEditor(s,null,n->saveStoryNote(s,n),()->storyMemory(s)),true),
                new Action(tr("Из библиотеки"),()->importStoryNote(s),false));
        button(body,tr("Подтянуть заметки"),()->{
            List<MemoryNote> previous=s.notes;s.snapshotMemory(notesLibrary);List<MemoryNote> next=s.notes;s.notes=previous;
            if(previous.equals(next)){toast(tr("Новых связанных заметок нет."));return;}
            if(replaceStoryNotes(s,next))storyMemory(s);
        });
        if(s.notes.isEmpty())emptyState(tr("Здесь пока нет заметок."));
        for(MemoryNote n:s.notes)noteCard(body,n,s);
        ui.button(root,tr("Вернуться к новелле"),()->chat(s),true);
    }
    private void importStoryNote(Story s){
        List<MemoryNote> available=notesLibrary.stream().filter(n->s.notes.stream().noneMatch(x->x.id().equals(n.id()))).toList();
        if(available.isEmpty()){toast(tr("Нет новых заметок в библиотеке."));return;}
        chooseCard(tr("Выбрать заметку"),available.stream().map(MemoryNote::title).toArray(String[]::new),1,List.of(),i->{
            List<MemoryNote> old=s.notes;if(!s.importMemory(available.get(i))){toast(tr("Заметка уже добавлена."));return;}
            List<MemoryNote> next=s.notes;s.notes=old;if(replaceStoryNotes(s,next))storyMemory(s);
        });
    }
    /** Independent per-novel targets; empty or 0 deliberately keeps the legacy behavior. */
    private final class ResponseWordEditor {
        private final EditText minimum,maximum;
        ResponseWordEditor(LinearLayout at,int min,int max){
            note(at,tr("Оставь 0 или пустое поле, чтобы не задавать границу. Это ориентир для модели, а не строгий лимит. При обрыве длинных ответов увеличь резерв в памяти новеллы."));
            LinearLayout fields=row(at);
            fields.setGravity(Gravity.TOP);
            LinearLayout left=column(),right=column();
            LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,-2,1);first.rightMargin=dp(ReplayUi.FIELD_GAP);
            fields.addView(left,first);fields.addView(right,new LinearLayout.LayoutParams(0,-2,1));
            minimum=field(left,tr("Минимум слов"),min==0?"":Integer.toString(min),false,tr("Без ограничения"));
            maximum=field(right,tr("Максимум слов"),max==0?"":Integer.toString(max),false,tr("Без ограничения"));
            minimum.setRawInputType(InputType.TYPE_CLASS_NUMBER);maximum.setRawInputType(InputType.TYPE_CLASS_NUMBER);
            minimum.setContentDescription(tr("Минимум слов"));maximum.setContentDescription(tr("Максимум слов"));
        }
        private int number(EditText input){
            input.setError(null);
            String raw=val(input);if(raw.isEmpty())return 0;
            try{
                if(!raw.matches("[0-9]+"))throw new NumberFormatException();
                int n=Integer.parseInt(raw);
                if(n<0||n>Story.MAX_RESPONSE_WORDS)throw new NumberFormatException();
                return n;
            }catch(NumberFormatException ex){
                input.requestFocus();input.setError(tf("Укажи целое число от 1 до %d, 0 или оставь поле пустым.",Story.MAX_RESPONSE_WORDS));return -1;
            }
        }
        boolean configure(Story story){
            int min=number(minimum);if(min<0)return false;
            int max=number(maximum);if(max<0)return false;
            if(!Story.validResponseWordRange(min,max)){
                maximum.requestFocus();maximum.setError(tr("Максимум не может быть меньше минимума."));return false;
            }
            story.minResponseWords=min;story.maxResponseWords=max;return true;
        }
    }
    private void editResponseWords(Story s){
        if(busy)return;
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL));
        ui.title(form,tr("Длина ответа"),ReplayUi.Heading.NAV);
        ResponseWordEditor words=new ResponseWordEditor(form,s.minResponseWords,s.maxResponseWords);
        ScrollView panel=new ScrollView(this);panel.addView(form);AlertDialog dialog=dialogBuilder().setView(panel).create();
        actionRow(form,new Action(tr("Отмена"),dialog::dismiss,false),new Action(tr("Сохранить"),()->{
            int oldMin=s.minResponseWords,oldMax=s.maxResponseWords;String stored=prefs.getString("stories",null);
            if(!words.configure(s))return;
            if(!store()){
                s.minResponseWords=oldMin;s.maxResponseWords=oldMax;SharedPreferences.Editor rollback=prefs.edit();
                if(stored==null)rollback.remove("stories");else rollback.putString("stories",stored);
                rollback.commit();toast(tr("Не сохранилось."));return;
            }
            dialog.dismiss();redrawAt(s);
        },true));showCardDialog(dialog);
    }
    private Switch contextBudgetSwitch(LinearLayout at,boolean enabled){
        Switch choice=new Switch(this);choice.setText(tr("Ограничивать контекст Replay"));
        choice.setContentDescription(tr("Ограничивать контекст Replay"));choice.setTextColor(ReplayUi.TEXT);
        choice.setChecked(enabled);choice.setMinHeight(dp(48));at.addView(choice,new LinearLayout.LayoutParams(-1,-2));
        note(at,tr("Если отключено, отправляется вся история, включая старые посты. Лимиты модели и расход токенов провайдера сохраняются."));
        return choice;
    }
    private boolean configureBudget(Story s,EditText window,EditText reserve){
        int w,r;try{w=Integer.parseInt(val(window));r=Integer.parseInt(val(reserve));}catch(NumberFormatException ex){window.setError(tr("Укажи целое число."));return false;}
        if(w<2048||w>131072){window.setError(tr("Окно должно быть от 2048 до 131072."));return false;}
        if(r<256||r>Math.min(8192,w/2)){reserve.setError(tr("Резерв должен быть от 256 до 8192 и не больше половины окна."));return false;}
        s.contextWindow=w;s.outputReserve=r;return true;
    }
    private void memoryBudget(Story s){
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,tr("Настроить бюджет"),ReplayUi.Heading.NAV);
        EditText window=field(form,tr("Окно контекста"),String.valueOf(s.contextWindow),false),reserve=field(form,tr("Резерв ответа"),String.valueOf(s.outputReserve),false);
        window.setRawInputType(InputType.TYPE_CLASS_NUMBER);reserve.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog dialog=dialogBuilder().setView(form).create();
        actionRow(form,new Action(tr("Отмена"),dialog::dismiss,false),new Action(tr("Сохранить"),()->{
            int oldW=s.contextWindow,oldR=s.outputReserve;if(!configureBudget(s,window,reserve))return;
            if(!store()){s.contextWindow=oldW;s.outputReserve=oldR;toast(tr("Не сохранилось."));return;}
            dialog.dismiss();storyMemory(s);
        },true));showCardDialog(dialog);
    }
    private void memoryPreview(Story s){
        MemoryContext.Preview preview=Models.previewContext(s,s.draft);
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,tr("Предпросмотр контекста"),ReplayUi.Heading.NAV);
        if(s.contextBudgetEnabled)note(form,tf("Вход ≈ %d токенов + резерв %d из %d.",Math.max(0,preview.estimatedTokens()-s.outputReserve),s.outputReserve,s.contextWindow));
        else {
            note(form,tr("Ограничение контекста Replay отключено."));
            note(form,tf("Вход ≈ %d токенов + резерв %d; лимит провайдера зависит от модели.",Math.max(0,preview.estimatedTokens()-s.outputReserve),s.outputReserve));
        }
        note(form,tf("Обязательные данные ≈ %d токенов.",Math.max(0,preview.mandatoryTokens()-s.outputReserve)));
        note(form,tf("Исключено заметок: %d, ранних постов: %d.",preview.excludedNotes(),preview.excludedPosts()));
        if(!preview.excludedTitles().isEmpty())note(form,String.join(" · ",preview.excludedTitles()));
        if(preview.overBudget()){
            TextView warning=label(form,tr("Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные."));ui.staticColor(warning,0xffffb19f);
        }
        note(form,tr("Данные, выбранные для следующего запроса:"));
        String technical=preview.contextJson();
        try {
            JSONObject payload=new JSONObject(technical),selected=payload.optJSONObject("context");
            if(selected!=null) {
                List<MemoryNote> included=MemoryNote.readNotes(selected.optJSONArray("notes"));
                label(form,tr("Включённые заметки"));
                if(included.isEmpty())note(form,tr("Здесь пока нет заметок."));
                for(MemoryNote n:included) {
                    label(form,n.title()+" · "+noteKindLabel(n.kind()));
                    note(form,n.text());
                    note(form,tr("Кому известно")+": "+noteVisibility(n,s));
                }
                JSONArray history=selected.optJSONArray("history");
                note(form,tf("Постов в контексте: %d.",history==null?0:history.length()));
            }
            technical=payload.toString(2);
        }catch(JSONException | IllegalArgumentException ignored){}
        TextView context=ui.text(form,technical,ReplayUi.LABEL_TEXT,ReplayUi.TEXT);context.setTextIsSelectable(true);
        context.setVisibility(View.GONE);
        Button json=ui.button(form,"JSON",()->context.setVisibility(context.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE),false);
        // Keep the readable preview first and put the optional technical payload immediately after its button.
        form.removeView(context);form.addView(context,form.indexOfChild(json)+1);
        ScrollView panel=new ScrollView(this);panel.addView(form);
        AlertDialog dialog=dialogBuilder().setView(panel).create();ui.button(form,tr("Закрыть"),dialog::dismiss,true);showCardDialog(dialog);
    }
    private void suggestPlotMemory(Story s){
        Models.Settings config=active();if(config==null)return;
        run(tr("Готовлю сюжетную память…"),()->models.summarize(config,s),suggestion->{
            if(suggestion==null||suggestion.isBlank()){toast(tr("Ответ модели не подошёл по формату. Можно повторить."));return;}
            LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
            ui.title(form,tr("Предложение сюжетной памяти"),ReplayUi.Heading.NAV);
            note(form,tr("Прочитай и при необходимости исправь текст. Без подтверждения память не изменится."));
            EditText text=field(form,tr("Текст заметки"),suggestion,true);text.setMinLines(5);
            ScrollView panel=new ScrollView(this);panel.addView(form);AlertDialog dialog=dialogBuilder().setView(panel).create();
            actionRow(form,new Action(tr("Отклонить"),dialog::dismiss,false),new Action(tr("Принять"),()->{
                if(val(text).isBlank()){text.setError(tr("Нужен текст"));return;}
                MemoryNote updated=new MemoryNote("plot-summary:"+s.id+":"+s.turns.size(),tr("Сюжетная память"),val(text),List.of(),MemoryNote.PLOT,List.of(),List.of(),List.of(s.id),List.of("author"),true,s.turns.size());
                if(saveStoryNote(s,updated)){dialog.dismiss();storyMemory(s);}
            },true));showCardDialog(dialog);
        });
    }
    private void newFolder(){folderEditor(null);}
    private void renameFolder(String id){folders.stream().filter(f->f.id().equals(id)).findFirst().ifPresent(this::folderEditor);}
    private void folderEditor(Backlog.Folder existing){
        boolean editing=existing!=null;LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(14),dp(ReplayUi.DIALOG_PADDING),dp(15));
        ui.title(form,editing?tr("Переименовать папку"):tr("Новая папка"),ReplayUi.Heading.NAV);
        EditText name=field(form,tr("Название папки"),editing?existing.name():"",false);AlertDialog dialog=dialogBuilder().setView(form).create();
        actionRow(form,new Action(editing?tr("Сохранить"):tr("Создать"),()->{
            String value=val(name);if(value.isBlank()){name.setError(tr("Нужно название"));return;}
            int index=editing?folders.indexOf(existing):-1;if(editing&&index<0){toast(tr("Папка не найдена."));dialog.dismiss();home();return;}
            Backlog.Folder updated=new Backlog.Folder(editing?existing.id():UUID.randomUUID().toString(),value);
            String previousFolders=prefs.getString("folders",null);
            if(editing)folders.set(index,updated);else folders.add(updated);
            if(!store()){if(editing)folders.set(index,existing);else folders.remove(updated);SharedPreferences.Editor rollback=prefs.edit();if(previousFolders==null)rollback.remove("folders");else rollback.putString("folders",previousFolders);rollback.commit();toast(tr("Не сохранилось."));return;}
            dialog.dismiss();home();
        },true),new Action(tr("Отмена"),dialog::dismiss,false));showCardDialog(dialog);
    }
    private void moveStory(Story s){ArrayList<String> names=new ArrayList<>();names.add(tr("Без папки"));folders.forEach(f->names.add(f.name()));chooseCard(tr("Переместить новеллу"),names.toArray(String[]::new),i->{String old=s.folderId;s.folderId=i==0?"":folders.get(i-1).id();if(!store()){s.folderId=old;toast(tr("Не сохранилось."));return;}if(current==s)redrawAt(s);else home();});}
    private void saveToLibraryPrompt(Story.Person p) {
        LinearLayout choice=column(); choice.setPadding(dp(20),dp(14),dp(20),dp(15));
        ui.title(choice,tr("Сохранить и в библиотеке?"),ReplayUi.Heading.NAV);
        note(choice,tr("Персонаж уже добавлен в эту новеллу."));
        AlertDialog d=dialogBuilder().setView(choice).create();
        actionRow(choice,new Action(tr("Отменить"),d::dismiss,false),
                new Action(tr("Сохранить"),()->{
                    d.dismiss();
                    if(library.stream().noneMatch(existing->existing.id().equals(p.id()))) {
                        library.add(p);
                        if(!store()) { library.remove(p); toast(tr("Библиотека не сохранилась.")); }
                    }
                },true));
        showCardDialog(d);
    }
    private static String defaultModel(String p) { return Models.defaultModel(p); }
    private static String providerHelp(String p) {
        return switch(p) {
            case Models.GROQ -> "Проверь доступность моделей и лимиты на своём аккаунте Groq.";
            case Models.ROUTER -> "Для бесплатного режима используй openrouter/free или модель с суффиксом :free.";
            case Models.NIM -> "Пробный доступ к Kimi и Qwen зависит от квоты и доступности в NVIDIA API Catalog.";
            case Models.SILICON -> "Проверь баланс, тариф и доступные кредиты SiliconFlow. Пробная квота может меняться.";
            case Models.DEEPSEEK -> "Прямой API DeepSeek платный. Для пробы проверь кредиты SiliconFlow.";
            case Models.KIMI -> "Прямой API Kimi платный. Для пробы проверь вариант NVIDIA NIM.";
            case Models.QWEN -> "Нужен ключ Pay-As-You-Go региона Singapore. Проверь квоту и расходы до использования.";
            default -> "";
        };
    }
    private void openOfficialPage(String href) {
        try { startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(href))); }
        catch(ActivityNotFoundException e) { toast(tr("Не удалось открыть браузер.")); }
    }
    /** A separate scrollable page, preserving the unsaved provider form (including in-memory input) on return. */
    private void apiKeyGuide(String selected) {
        if(busy)return;
        View settingsCanvas=(View)root.getParent();
        LinearLayout settingsRoot=root,settingsBody=body;
        ScrollView settingsScroll=scroll;
        Consumer<ReaderFont.Imported> fontCallback=onFontInstalled;
        int offset=settingsScroll.getScrollY();
        WindowInsetsController controls=getWindow().getInsetsController();
        if(controls!=null)controls.hide(WindowInsets.Type.ime());
        page("apiGuide",tr("API-ключи"));
        apiGuideBack=()->{
            apiGuideBack=null; screen="settings"; root=settingsRoot; body=settingsBody;scroll=settingsScroll;
            onFontInstalled=fontCallback;
            setContentView(settingsCanvas);
            settingsScroll.post(()->settingsScroll.scrollTo(0,offset));
        };
        LinearLayout bar=(LinearLayout)root.getChildAt(0);
        ImageButton back=ui.icon(bar,ReplayUi.Glyph.BACK,tr("Вернуться к настройкам"),()->navigateBack());
        bar.removeView(back);bar.addView(back,0);
        LinearLayout intro=ui.card(body,false);
        ui.eyebrow(intro,tr("ПОДКЛЮЧЕНИЕ ПРОВАЙДЕРА"));
        note(intro,tr("Если провайдер использует API-ключ: открой официальный сайт, создай ключ, скопируй его и вернись в Replay. Укажи ID доступной модели, вставь ключ и нажми «Сохранить»."));
        note(intro,tr("Не отправляй ключ в чат и не показывай его на скриншотах. При утечке отзови ключ на сайте провайдера и создай новый."));
        note(intro,tr("Replay хранит отдельный список ключей каждого провайдера на этом устройстве. Новый ключ добавляется только после сохранения. Чтобы снова использовать старый, выбери его и сохрани настройки."));
        note(intro,tr("Лимиты, цены и модели меняются. Перепроверь свой тариф, прежде чем отправлять запросы. «Проверить подключение» отправляет запрос и может расходовать квоту."));
        // Keep the selected provider first, with every other guide still available on the same page.
        List<String> providers=new ArrayList<>(Arrays.asList(PROVIDERS));
        if(providers.remove(selected))providers.add(0,selected);
        for(String provider:providers){
            ApiKeyGuide.Entry entry=ApiKeyGuide.entry(provider);
            LinearLayout card=ui.card(body,true);
            ui.title(card,tr(entry.provider()),ReplayUi.Heading.CARD);
            note(card,tr(entry.steps()));
            String defaultId=defaultModel(provider);
            if(!defaultId.isEmpty()&&!Models.CHATGPT.equals(provider))note(card,tf("ID модели по умолчанию: %s",defaultId));
            if(!entry.url().isEmpty())button(card,tr("Открыть официальный сайт"),()->openOfficialPage(entry.url()));
        }
        ui.button(body,tr("Вернуться к настройкам"),()->navigateBack(),true);
    }
    private static final String CHATGPT_USAGE="https://chatgpt.com/settings/usage";
    private String chatGPTModelKey(){
        // Never reuse another ChatGPT account's model choice, even with an identical email.
        return "chatgpt.model."+chatGPT.activeAccountId();
    }
    private String savedChatGPTModel(){
        String account=chatGPT.activeAccountId();
        return account==null||account.isBlank()?"":prefs.getString(chatGPTModelKey(),"");
    }
    private void showChatGPTWelcome(){
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,tr("Ты используешь план ChatGPT"),ReplayUi.Heading.NAV);
        note(form,tr("Допустимые запросы в Replay используют лимиты твоего плана или кредиты ChatGPT. Управлять использованием можно в настройках ChatGPT."));
        AlertDialog d=dialogBuilder().setView(form).create();
        button(form,tr("Управление использованием"),()->openOfficialPage(CHATGPT_USAGE));
        ui.button(form,tr("Понятно"),d::dismiss,true);
        showCardDialog(d);
    }
    private void showChatGPTLimit(){
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,tr("Лимит ChatGPT исчерпан"),ReplayUi.Heading.NAV);
        note(form,tr("Проверь лимит плана или лимит Replay в настройках ChatGPT. Запрос не будет автоматически повторён или отправлен другому провайдеру."));
        AlertDialog d=dialogBuilder().setView(form).create();
        actionRow(form,new Action(tr("Закрыть"),d::dismiss,false),new Action(tr("Управление использованием"),()->{d.dismiss();openOfficialPage(CHATGPT_USAGE);},true));
        showCardDialog(d);
    }
    private void connectChatGPT(boolean newAccount,Runnable refresh) {
        if(busy)return;
        final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        ProgressDialog dialog=new ProgressDialog(this,dialogTheme());
        dialog.setMessage(tr("Заверши вход в браузере и вернись в Replay."));
        dialog.setCancelable(false);
        dialog.setButton(DialogInterface.BUTTON_NEGATIVE,tr("Отменить"),(d,w)->{
            cancelled.set(true);chatGPT.cancelSignIn();
        });
        dialog.show();progress=dialog;chatGPTSigningIn=true;
        launchWithError(()->{
            String href=chatGPT.beginSignIn(newAccount);
            CompletableFuture<Boolean> opened=new CompletableFuture<>();
            runOnUiThread(()->{
                if(cancelled.get()||isDestroyed()||isFinishing()){ opened.complete(false);return; }
                try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(href)).addCategory(Intent.CATEGORY_BROWSABLE));opened.complete(true);}
                catch(ActivityNotFoundException e){opened.completeExceptionally(new IOException("Не удалось открыть браузер."));}
            });
            try{
                if(!opened.get(30,TimeUnit.SECONDS)||cancelled.get())throw new IOException("Вход в ChatGPT отменён.");
                chatGPT.finishSignIn();
                return chatGPT.isAuthorized()&&chatGPT.consumeFirstUsageNotice();
            }finally{chatGPT.cancelSignIn();}
        },first->{
            chatGPTSigningIn=false;dialog.dismiss();progress=null;refresh.run();
            if(first)showChatGPTWelcome();
            else if(!chatGPT.isAuthorized())toast(tr("Разрешение на использование плана ChatGPT не предоставлено."));
        },error->{chatGPTSigningIn=false;dialog.dismiss();progress=null;refresh.run();});
    }
    private final class ChatGPTSettings {
        final LinearLayout panel;
        List<ChatGPTSession.Model> catalog=List.of();
        boolean loaded;
        Spinner modelPicker;
        ChatGPTSettings(LinearLayout panel){this.panel=panel;render();}
        void reset(){
            catalog=List.of();loaded=false;render();
        }
        String selectedModel(){
            if(!chatGPT.isAuthorized())return "";
            if(!loaded)return savedChatGPTModel();
            int index=modelPicker==null?0:modelPicker.getSelectedItemPosition();
            return index>0&&index<=catalog.size()?catalog.get(index-1).slug():"";
        }
        void render(){
            panel.removeAllViews();modelPicker=null;
            ui.eyebrow(panel,tr("ИСПОЛЬЗОВАНИЕ ПЛАНА CHATGPT"));
            note(panel,tr("Войди через системный браузер, чтобы использовать допустимые запросы на своём плане или балансе кредитов ChatGPT. Replay не запрашивает пароль или API-ключ ChatGPT."));
            note(panel,tr("В режиме ChatGPT резерв ответа помогает оценить контекст, но не ограничивает длину ответа или расход плана."));
            String email=chatGPT.email();
            if(email!=null&&!email.isBlank())label(panel,tf("Аккаунт ChatGPT: %s",email));
            note(panel,tr(chatGPT.isAuthorized()?"План ChatGPT разрешён.":"План ChatGPT не подключён."));
            if(chatGPT.isAuthorized()){
                note(panel,tr("Запросы отправляются в OpenAI, а не исполняются локально на телефоне. История остаётся в Replay, но нужные для генерации данные передаются модели."));
                if(loaded){
                    modelPicker=new Spinner(MainActivity.this);ui.spinner(modelPicker);panel.addView(modelPicker);
                    ArrayList<String> names=new ArrayList<>();names.add(tr("Выбери модель ChatGPT"));
                    for(ChatGPTSession.Model model:catalog){String display=model.displayName();names.add(display==null||display.isBlank()||display.equals(model.slug())?model.slug():display+" · "+model.slug());}
                    modelPicker.setContentDescription(tr("Выбери модель ChatGPT"));
                    modelPicker.setAdapter(new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_dropdown_item,names));
                    String chosen=savedChatGPTModel();
                    for(int i=0;i<catalog.size();i++)if(catalog.get(i).slug().equals(chosen)){modelPicker.setSelection(i+1);break;}
                    if(catalog.isEmpty())note(panel,tr("Нет доступных моделей ChatGPT."));
                }else if(!savedChatGPTModel().isBlank())note(panel,tf("Выбранная модель: %s",savedChatGPTModel()));
                ui.button(panel,tr("Загрузить доступные модели"),()->run(tr("Загружаю модели ChatGPT…"),chatGPT::listModels,list->{catalog=List.copyOf(list);loaded=true;render();}),true);
            }
            if(!chatGPT.isAuthorized())ui.button(panel,tr("Продолжить с ChatGPT"),()->connectChatGPT(false,this::reset),true);
            else button(panel,tr("Продолжить с ChatGPT"),()->connectChatGPT(false,this::reset));
            if(!chatGPT.accounts().isEmpty()){
                button(panel,tr("Выбрать аккаунт ChatGPT"),()->{
                    List<ChatGPTSession.Account> accounts=List.copyOf(chatGPT.accounts());
                    if(accounts.isEmpty())return;
                    chooseCard(tr("Выбрать аккаунт ChatGPT"),accounts.stream().map(account->account.label()+(account.authorized()?"":" · "+tr("Без разрешения плана"))).toArray(String[]::new),1,List.of(),index->
                            run(tr("Переключаю аккаунт…"),()->{chatGPT.selectAccount(accounts.get(index).clientId());return true;},unused->reset()));
                });
                button(panel,tr("Добавить другой аккаунт ChatGPT"),()->connectChatGPT(true,this::reset));
                button(panel,tr("Выйти из ChatGPT"),()->confirmCard(tr("Выйти из ChatGPT?"),tr("Сеанс Replay отключится; история и ключи других провайдеров сохранятся."),tr("Выйти"),()->run(tr("Отключаю ChatGPT…"),chatGPT::signOut,revoked->{
                    reset();toast(tr(revoked?"Сеанс ChatGPT отключён.":"Сеанс удалён на устройстве. Проверь разрешения в ChatGPT."));
                })));
            }
            button(panel,tr("Управление использованием"),()->openOfficialPage(CHATGPT_USAGE));
        }
    }
    /** Settings edits are pending until Save; selecting a row never sends a request or changes the live key. */
    private final class ProviderKeyHistory {
        final LinearLayout panel;
        Vault.Snapshot snapshot;
        Spinner picker;
        String provider="";
        ProviderKeyHistory(LinearLayout panel){this.panel=panel;}
        String selectedId(){
            if(picker==null||snapshot==null)return "";
            int i=picker.getSelectedItemPosition();
            return i>0&&i<=snapshot.keys().size()?snapshot.keys().get(i-1).id():"";
        }
        private String label(Vault.KeyInfo info){
            return tf("Ключ %d: %s",info.number(),info.masked());
        }
        void render(String p){
            provider=p;panel.removeAllViews();snapshot=null;picker=null;
            boolean usable=!Models.DEMO.equals(p)&&!Models.CHATGPT.equals(p);
            panel.setVisibility(usable?View.VISIBLE:View.GONE);
            if(!usable)return;
            ui.eyebrow(panel,tr("СОХРАНЁННЫЕ КЛЮЧИ"));
            try{snapshot=vault.snapshot(p);}
            catch(Exception unavailable){note(panel,tr("Не удалось прочитать защищённое хранилище ключей. Данные не изменены."));return;}
            if(snapshot.legacyUnavailable())note(panel,tr("Не удалось расшифровать старый ключ. Он оставлен без изменений; можешь добавить новый."));
            if(snapshot.keys().isEmpty()){note(panel,tr("Ключ ещё не сохранён."));return;}
            note(panel,tf("Сохранено ключей: %d",snapshot.keys().size()));
            ArrayList<String> names=new ArrayList<>();names.add(tr("Без выбранного ключа"));
            int active=0;
            for(int i=0;i<snapshot.keys().size();i++){
                Vault.KeyInfo info=snapshot.keys().get(i);String title=label(info);
                if(info.id().equals(snapshot.selectedId())){active=i+1;title+=" · "+tr("Активный ключ");}
                names.add(title);
            }
            picker=new Spinner(MainActivity.this);ui.spinner(picker);panel.addView(picker);
            picker.setContentDescription(tr("Сохранённые API-ключи"));
            picker.setAdapter(new ArrayAdapter<>(MainActivity.this,android.R.layout.simple_spinner_dropdown_item,names));
            picker.setSelection(active);
            Button remove=button(panel,tr("Удалить выбранный ключ"),()->{
                String id=selectedId();
                if(id.isEmpty()){toast(tr("Выбери ключ для удаления."));return;}
                Vault.KeyInfo info=snapshot.keys().stream().filter(k->k.id().equals(id)).findFirst().orElse(null);
                if(info==null)return;
                String selectedProvider=provider;
                confirmCard(tr("Удалить ключ?"),label(info)+"\n"+tr("Удаляется только этот ключ из Replay. На сайте провайдера он не отзывается."),tr("Удалить"),()->{
                    try{vault.remove(selectedProvider,id);render(selectedProvider);toast(tr("Ключ удалён."));}
                    catch(Exception unavailable){toast(tr("Не удалось удалить ключ."));}
                });
            });
            remove.setEnabled(active>0);
            picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onNothingSelected(AdapterView<?> view){remove.setEnabled(false);}
                public void onItemSelected(AdapterView<?> view,View child,int index,long id){remove.setEnabled(index>0);}
            });
            note(panel,tr("Если введён новый ключ, при сохранении он будет добавлен и выбран. Иначе сохранится выбранный ключ."));
        }
        void save(String p,String input)throws Exception{
            if(!input.isBlank())vault.save(p,input);
            else vault.select(p,selectedId());
        }
        String forCheck(String p,String input)throws Exception{
            return input.isBlank()?vault.key(p,selectedId()):input;
        }
    }
    private Models.Settings active() {
        String p = prefs.getString("provider", Models.DEMO);
        if(Models.CHATGPT.equals(p)){
            if(!chatGPT.isAuthorized()){toast(tr("Подключи план ChatGPT в настройках."));return null;}
            String model=savedChatGPTModel();
            if(model.isBlank()){toast(tr("Выбери доступную модель ChatGPT в настройках."));return null;}
            return new Models.Settings(p,model,"");
        }
        try { return new Models.Settings(p,prefs.getString("model." + p,defaultModel(p)), Models.DEMO.equals(p) ? "" : vault.read(p)); }
        catch (Exception e) { toast(tr("Ключ не читается. Введи его заново в настройках.")); return null; }
    }
    private void settings() {
        page("settings",tr("Настройки"));
        LinearLayout languagePanel=ui.card(body,false);ui.eyebrow(languagePanel,tr("ЯЗЫК ИНТЕРФЕЙСА"));
        Spinner uiLanguage=languagePicker(languagePanel,tr("Язык приложения"),interfaceLanguage);
        ui.button(languagePanel,tr("Применить язык"),()->{String selected=pickedLanguage(uiLanguage);if(!prefs.edit().putString("ui.language",selected).commit()){toast(tr("Язык не сохранился."));return;}interfaceLanguage=selected;settings();},true);
        LinearLayout provider=ui.card(body,false);
        String p=prefs.getString("provider",Models.DEMO);
        LinearLayout providerTitle=row(provider);providerTitle.setGravity(Gravity.CENTER_VERTICAL);
        TextView providerHeading=ui.eyebrow(providerTitle,tr("МОДЕЛИ"));providerHeading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        note(provider,tr("В Демо всё происходит на устройстве. Если выберешь реального провайдера, он получит нужные для продолжения данные истории."));
        Spinner choice=new Spinner(this); ui.spinner(choice); provider.addView(choice);
        choice.setContentDescription(tr("Провайдер модели"));
        ui.icon(providerTitle,ReplayUi.Glyph.HELP,tr("Как получить API-ключи"),()->apiKeyGuide(PROVIDERS[Math.max(0,choice.getSelectedItemPosition())]));
        choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,Arrays.stream(PROVIDERS).map(this::tr).toArray(String[]::new)));
        choice.setSelection(Math.max(0, Arrays.asList(PROVIDERS).indexOf(p)));
        LinearLayout traditional=column();provider.addView(traditional);
        EditText model = field(traditional, tr("ID модели"), "", false);
        LinearLayout keyHistoryPanel=column();traditional.addView(keyHistoryPanel);
        ProviderKeyHistory keyHistory=new ProviderKeyHistory(keyHistoryPanel);
        EditText key=field(traditional,tr("Новый API-ключ"),"",false);
        model.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setImeOptions(key.getImeOptions()|android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        key.setSaveEnabled(false);
        key.setOnFocusChangeListener((view,focused)->{
            if(focused)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        });
        TextView info = note(traditional,"");
        TextView quota=note(traditional,"");
        Button qwen=button(traditional,tr("Подставить Qwen"),()->{
            String s=PROVIDERS[choice.getSelectedItemPosition()];
            model.setText(Models.NIM.equals(s)?Models.NIM_QWEN:Models.GROQ_QWEN);
        });
        Button kimi=button(traditional,tr("Подставить Kimi"),()->model.setText(Models.NIM_KIMI));
        for(View option:new View[]{quota,qwen,kimi}) option.setVisibility(View.GONE);
        LinearLayout chatPanel=column();provider.addView(chatPanel);
        ChatGPTSettings account=new ChatGPTSettings(chatPanel);
        chatPanel.setVisibility(View.GONE);
        ui.button(provider,tr("Сохранить"), () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if(Models.CHATGPT.equals(s)){
                if(!chatGPT.isAuthorized()){toast(tr("Подключи план ChatGPT в настройках."));return;}
                String chosen=account.selectedModel();
                if(chosen.isBlank()){toast(tr("Выбери доступную модель ChatGPT в настройках."));return;}
                if(!prefs.edit().putString("provider",s).putString(chatGPTModelKey(),chosen).commit()){toast(tr("Настройки не сохранились."));return;}
                toast(tr("Провайдер сохранён."));home();return;
            }
            if (!Models.DEMO.equals(s) && val(model).isBlank()) { model.setError(tr("Укажи ID модели")); return; }
            try {
                if (!Models.DEMO.equals(s)) keyHistory.save(s,val(key));
                if (!prefs.edit().putString("provider",s).putString("model."+s,val(model)).commit())
                    throw new IOException(tr("Настройки не сохранились."));
                toast(tr("Провайдер сохранён.")); home();
            } catch (Exception e) { toast(tr("Не удалось сохранить настройки.")); }
        },true);
        button(provider,tr("Проверить подключение"), () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (Models.DEMO.equals(s)) { toast(tr("Демо работает локально.")); return; }
            if(Models.CHATGPT.equals(s)){
                if(!chatGPT.isAuthorized()){toast(tr("Подключи план ChatGPT в настройках."));return;}
                String chosen=account.selectedModel();
                if(chosen.isBlank()){toast(tr("Выбери доступную модель ChatGPT в настройках."));return;}
                Models.Settings c=new Models.Settings(s,chosen,"");
                run(tr("Проверяю API…"),()->{models.check(c);return true;},unused->toast(tr("Модель ответила.")));return;
            }
            try {
                String k = keyHistory.forCheck(s,val(key));
                if(k.isBlank()){toast(tr("Выбери сохранённый ключ или введи новый."));return;}
                if(!Vault.validToken(k)){toast(tr("Ключ содержит недопустимые символы."));return;}
                Models.Settings c = new Models.Settings(s,val(model),k);
                run(tr("Проверяю API…"), () -> { models.check(c); return true; }, x -> toast(tr("Модель ответила.")));
            } catch (Exception e) { toast(tr("Не удалось прочитать ключ. Введи его заново.")); }
        });
        final int[] lastProvider={-1};
        AdapterView.OnItemSelectedListener providerChanged=new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> a) {}
            @Override public void onItemSelected(AdapterView<?> a,View v,int pos,long id) {
                if(pos<0||pos>=PROVIDERS.length||pos==lastProvider[0])return;lastProvider[0]=pos;
                String s=PROVIDERS[pos]; boolean on=pos!=0,usingChat=Models.CHATGPT.equals(s);
                traditional.setVisibility(usingChat?View.GONE:View.VISIBLE);
                chatPanel.setVisibility(usingChat?View.VISIBLE:View.GONE);
                key.setText("");key.clearFocus();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                keyHistory.render(s);
                if(usingChat)return;
                model.setEnabled(on);key.setEnabled(on);
                model.setText(prefs.getString("model."+s, defaultModel(s)));
                quota.setText(tr(providerHelp(s))); quota.setVisibility(quota.length()>0?View.VISIBLE:View.GONE);
                qwen.setText(Models.NIM.equals(s)?tr("Подставить Qwen 4"):tr("Подставить Qwen 3.8 (план Free)"));
                qwen.setVisibility((Models.NIM.equals(s)||Models.GROQ.equals(s))?View.VISIBLE:View.GONE);
                kimi.setVisibility(Models.NIM.equals(s)?View.VISIBLE:View.GONE);
                info.setText(!on?tr("Демо не требует ключа."):"");info.setVisibility(on?View.GONE:View.VISIBLE);
            }
        };
        choice.setOnItemSelectedListener(providerChanged);
        providerChanged.onItemSelected(choice,null,Math.max(0,choice.getSelectedItemPosition()),0);
        appearanceSettings();
        LinearLayout backups=ui.card(body,true);
        LinearLayout backupHeading=row(backups); backupHeading.setGravity(Gravity.CENTER_VERTICAL);
        TextView backupTitle=ui.eyebrow(backupHeading,tr("РЕЗЕРВНАЯ КОПИЯ"));
        backupTitle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        ui.icon(backupHeading,ReplayUi.Glyph.HELP,tr("Что входит в резервную копию"),this::backupHelp);
        ui.button(backups,tr("Сделать резервную копию"),this::writeBackup,true);
        button(backups,tr("Импортировать"),this::openBackup);
        nav(tr("Настройки"));
    }
    private Appearance savedAppearance() {
        return new Appearance(Appearance.migrateSize(prefs.getInt("ui.textSize",Appearance.DEFAULT_SIZE)),
                prefs.getInt("ui.accentHue",Appearance.DEFAULT_HUE),
                prefs.getInt("ui.accentBrightness",Appearance.DEFAULT_BRIGHTNESS),
                prefs.getBoolean("ui.monochrome",false));
    }
    private Typeface typeface(String key) {
        if(ReaderFont.BOOK.equals(key)) return ui.bookTypeface();
        if(ReaderFont.CUSTOM.equals(key) && customReader!=null) return customReader;
        return ReaderFont.builtIn(key);
    }
    private void chooseReaderFont() {
        Intent open=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        open.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"font/*","application/octet-stream","application/x-font-ttf",
                "application/x-font-opentype","application/x-font-truetype","application/font-sfnt","application/x-font-otf"});
        try { startActivityForResult(open,FONT); }
        catch(ActivityNotFoundException e) { toast(tr("Нет приложения для выбора шрифта.")); }
    }
    private void importReaderFont(android.net.Uri uri) {
        run(tr("Читаю шрифт…"),()->ReaderFont.importFont(getContentResolver(),uri,getFilesDir()),imported->{
            File previous=ReaderFont.selectedFile(getFilesDir(),prefs);
            if(!prefs.edit().putString(ReaderFont.FILE,imported.file().getName()).putString(ReaderFont.LABEL,imported.name())
                    .putString(ReaderFont.CHOICE,ReaderFont.CUSTOM).commit()) {
                imported.file().delete(); toast(tr("Шрифт не сохранился.")); return;
            }
            customReader=imported.face();
            ui.readTypeface(customReader);
            ui.applyTo((View)root.getParent());
            if(previous!=null && !previous.equals(imported.file())) previous.delete();
            if(onFontInstalled!=null) onFontInstalled.accept(imported);
            toast(tr("Шрифт подключён."));
        });
    }
    private void appearanceSettings() {
        Appearance current=savedAppearance();
        LinearLayout look=ui.card(body,false);
        ui.eyebrow(look,tr("ОФОРМЛЕНИЕ"));
        TextView fontLabel=note(look,tr("Шрифт новеллы"));
        Spinner font=new Spinner(this); font.setId(View.generateViewId());
        fontLabel.setLabelFor(font.getId()); ui.spinner(font); look.addView(font);
        String[] ids={ReaderFont.BOOK,ReaderFont.SYSTEM,ReaderFont.SERIF,ReaderFont.MONO,ReaderFont.CUSTOM};
        Runnable reloadFont=()->{
            ArrayList<String> labels=new ArrayList<>(List.of("TT2020 Style E",tr("Системный"),tr("С засечками"),tr("Моноширинный")));
            if(customReader!=null) labels.add(prefs.getString(ReaderFont.LABEL,tr("Шрифт с устройства")));
            font.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
            int pos=Arrays.asList(ids).indexOf(ReaderFont.choice(prefs));
            font.setSelection(pos>=0 && pos<labels.size()?pos:0);
        };
        reloadFont.run();
        button(look,tr("Выбрать файл шрифта"),this::chooseReaderFont);
        onFontInstalled=x->reloadFont.run();
        TextView sizeLabel=note(look,tr("Размер текста"));
        SeekBar size=new SeekBar(this); size.setId(View.generateViewId());
        sizeLabel.setLabelFor(size.getId());
        size.setMin(Appearance.MIN_SIZE); size.setMax(Appearance.MAX_SIZE); size.setProgress(current.size()); look.addView(size);
        Switch monochrome=new Switch(this);monochrome.setText(tr("Монохромный режим"));monochrome.setTextColor(ReplayUi.TEXT);
        monochrome.setMinHeight(dp(48));monochrome.setChecked(current.monochrome());ui.switchPalette(monochrome,current);
        look.addView(monochrome,new LinearLayout.LayoutParams(-1,-2));
        note(look,tr("Градации серого вместо цветного акцента. Выбранные оттенки и фотографии сохраняются."));
        TextView hueLabel=note(look,tr("Оттенок акцента"));
        SeekBar hue=new SeekBar(this); hue.setId(View.generateViewId()); hueLabel.setLabelFor(hue.getId());
        hue.setMax(359); hue.setProgress(current.hue()); look.addView(hue);ui.rainbow(hue);LinearLayout paletteRow=ui.paletteSwatches(look);
        TextView brightnessLabel=note(look,tr("Яркость акцента"));
        SeekBar brightness=new SeekBar(this); brightness.setId(View.generateViewId()); brightnessLabel.setLabelFor(brightness.getId());
        brightness.setMax(100); brightness.setMin(10); brightness.setProgress(current.brightness()); look.addView(brightness);
        LinearLayout exampleRow=row(look); exampleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView swatch=ui.text(exampleRow,tr("Акцент"),15,ReplayUi.INK);
        LinearLayout.LayoutParams swatchSize=new LinearLayout.LayoutParams(0,-2,1);
        swatchSize.rightMargin=dp(10); swatch.setLayoutParams(swatchSize);
        swatch.setGravity(Gravity.CENTER); swatch.setMinHeight(dp(44));
        TextView prose=ui.text(exampleRow,tr("На лестнице тихо отсчитывали шаги."),19,ReplayUi.TEXT);
        prose.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1.8f));
        ui.reader(prose);
        java.util.function.Supplier<String> selectedFont=()->{
            int pos=font.getSelectedItemPosition();
            return pos>=0 && pos<ids.length?ids[pos]:ReaderFont.BOOK;
        };
        font.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> list) {}
            @Override public void onItemSelected(AdapterView<?> list,View v,int pos,long id) {
                prose.setTypeface(typeface(selectedFont.get()));
            }
        });
        java.util.function.Supplier<Appearance> selection=()->new Appearance(
                size.getProgress(),
                hue.getProgress(),brightness.getProgress(),monochrome.isChecked());
        Runnable preview=()-> {
            Appearance next=selection.get();
            ui.scaleText(root,next.scale());
            sizeLabel.setText(tf("Размер текста: %d%%",next.size()));
            size.setContentDescription(tf("Размер текста, %d процентов",next.size()));
            hueLabel.setText(tf("Оттенок акцента: %d°",next.hue()));
            hue.setEnabled(!next.monochrome());ui.rainbow(hue,next);ui.switchPalette(monochrome,next);
            brightnessLabel.setText(tf("Яркость акцента: %d%%",next.brightness()));
            hue.setContentDescription(tf("Оттенок акцента, %d градусов",next.hue()));
            brightness.setContentDescription(tf("Яркость акцента, %d процентов",next.brightness()));
            prose.setTextSize(19*next.scale());
            prose.setTypeface(typeface(selectedFont.get()));
            swatch.setTextSize(15*next.scale());
            swatch.setTextColor(next.onAccent());
            android.graphics.drawable.GradientDrawable tile=new android.graphics.drawable.GradientDrawable();
            tile.setColor(next.accent()); tile.setCornerRadius(dp(ReplayUi.CONTROL_RADIUS));
            swatch.setBackground(tile);
            android.content.res.ColorStateList tint=android.content.res.ColorStateList.valueOf(next.accentOnDark());
            size.setProgressTintList(tint); size.setThumbTintList(tint);
            hue.setThumbTintList(tint);
            ui.brightnessTrack(brightness,next); brightness.setThumbTintList(tint);ui.updatePalette(paletteRow,next);
        };
        SeekBar.OnSeekBarChangeListener change=new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s,int progress,boolean user) { preview.run(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        hue.setOnSeekBarChangeListener(change); brightness.setOnSeekBarChangeListener(change);
        size.setOnSeekBarChangeListener(change);
        monochrome.setOnCheckedChangeListener((v,checked)->preview.run());
        preview.run();
        ui.button(look,tr("Применить оформление"),()-> {
            Appearance next=selection.get();
            if(!prefs.edit().putInt("ui.textSize",next.size()).putInt("ui.accentHue",next.hue())
                    .putInt("ui.accentBrightness",next.brightness()).putBoolean("ui.monochrome",next.monochrome())
                    .putString(ReaderFont.CHOICE,selectedFont.get()).commit()) {
                toast(tr("Оформление не сохранилось.")); return;
            }
            setTheme(next.monochrome()?R.style.Theme_Replay_Monochrome:R.style.Theme_Replay);
            ui.appearance(next);
            ui.readTypeface(typeface(selectedFont.get()));
            ui.applyTo((View)root.getParent());
            preview.run();
            toast(tr("Оформление сохранено."));
        },true);
        button(look,tr("Исходный акцент и размер"),()-> {
            size.setProgress(Appearance.DEFAULT_SIZE);
            hue.setProgress(Appearance.DEFAULT_HUE); brightness.setProgress(Appearance.DEFAULT_BRIGHTNESS);
            preview.run();
        });
    }
    private void chat(Story s) { chat(s,false); }
    private void chat(Story s,boolean animateNew) {
        int previousOffset=animateNew && current==s && scroll!=null?scroll.getScrollY():-1;
        page("chat",s.title,()->storyMenu(s),s.appearance(savedAppearance())); current=s;
        prefs.edit().putString("ui.resume",s.id).apply();
        LinearLayout info=ui.card(body,false);
        ui.eyebrow(info,tr("АРХИВ НОВЕЛЛЫ"));
        LinearLayout role=row(info); role.setGravity(Gravity.CENTER_VERTICAL);
        Story.Person activePerson=s.people.get(s.player);
        ui.avatar(role,activePerson,38);
        LinearLayout status=column(); role.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        label(status,tf("Активный персонаж: %s",activePerson.name()));
        note(status,tr(prefs.getString("provider",Models.DEMO)));
        HorizontalScrollView roster=new HorizontalScrollView(this);
        roster.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=new LinearLayout(this);
        roster.addView(strip);
        info.addView(roster,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<s.people.size();i++) {
            int index=i;
            Story.Person p=s.people.get(i);
            LinearLayout chip=ui.bubble(strip,false);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(124),-2);
            lp.rightMargin=dp(6); chip.setLayoutParams(lp);
            chip.setMinimumHeight(dp(48)); ui.avatar(chip,p,29);
            TextView name=ui.text(chip,p.name(),14,ReplayUi.TEXT);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END);
            if(i==s.player) {
                ui.activeOutline(chip);
                ui.accentText(name);
                chip.setStateDescription(tr("Активный персонаж"));
            }
            chip.setContentDescription(tf("Карточка персонажа: %s",p.name()));
            chip.setTooltipText(p.name());
            chip.setFocusable(true);
            chip.setOnClickListener(v->{ if(!busy) editStoryPerson(s,index); });
        }
        ui.eyebrow(body,tr("ТЕКСТ НОВЕЛЛЫ"));
        List<String> scenes=s.scenes();
        View lastScene=null;
        chatPostActions=null;
        for(int post=0;post<scenes.size();post++) { String scene=scenes.get(post);
            LinearLayout bubble=ui.bubble(body,true);
            ui.reader(ui.text(bubble,scene,19,ReplayUi.TEXT),s.formattingEnabled);
            lastScene=bubble;
            revisionControls(body,bubble,s,post);
            if(s.revisionCount(post)>1) revisionSwipe(bubble,s,post);
        }
        typing=ui.bubble(body,false); ui.typing(typing);
        typing.setVisibility(View.GONE);
        nextActions=column(); body.addView(nextActions);
        if(!s.turns.isEmpty()) {

            List<String> options=s.turns.get(s.turns.size()-1).options();
            LinearLayout optionsBlock=ui.card(nextActions,true);
            optionsBlock.setPadding(0,dp(3),dp(3),dp(3));
            int number=0;
            for(String option:options) {
                if(number>0) {
                    View divider=new View(this);
                    divider.setBackgroundColor(ui.color(ReplayUi.LINE));
                    optionsBlock.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
                }
                int i=++number;
                LinearLayout optionRow=row(optionsBlock);
                optionRow.setGravity(Gravity.CENTER_VERTICAL);
                ui.icon(optionRow,ReplayUi.Glyph.SEND,tf("Отправить вариант %d",i),20,48,48,()->send(s,option));
                TextView text=ui.text(optionRow,option,15,ReplayUi.TEXT);
                text.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                text.setPadding(0,dp(5),dp(2),dp(5));
                ui.icon(optionRow,ReplayUi.Glyph.INSERT,tf("Вставить вариант %d для правки",i),16,48,48,()->{
                    if(busy) return;
                    int a=composer.getSelectionStart(), b=composer.getSelectionEnd();
                    if(a<0 || b<0) a=b=composer.length();
                    composer.getText().replace(Math.min(a,b),Math.max(a,b),option);
                    composer.requestFocus();
                    if(composer.getWindowInsetsController()!=null)
                        composer.getWindowInsetsController().show(WindowInsets.Type.ime());
                });
            }
        }
        addChatJump(scroll);
        LinearLayout fixed=row(root);
        fixed.setGravity(Gravity.BOTTOM);ui.composerChrome(fixed);
        fixed.setPadding(dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.ROW_GAP),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.ROW_GAP));
        LinearLayout.LayoutParams composerBar=(LinearLayout.LayoutParams)fixed.getLayoutParams();composerBar.topMargin=dp(ReplayUi.ROW_GAP);composerBar.bottomMargin=dp(ReplayUi.FIELD_GAP);fixed.setLayoutParams(composerBar);
        ui.avatar(fixed,activePerson,34);
        FrameLayout avatar=(FrameLayout)fixed.getChildAt(0);
        LinearLayout.LayoutParams avatarParams=(LinearLayout.LayoutParams)avatar.getLayoutParams();
        avatarParams.gravity=Gravity.CENTER_VERTICAL; avatar.setLayoutParams(avatarParams);
        composer=new EditText(this);
        composer.setHint(tr("Твой следующий ход")); composer.setText(s.draft); composer.setMaxLines(5);
        composer.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ui.composer(composer);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1); cp.rightMargin=dp(8);
        fixed.addView(composer,cp);
        composer.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence x,int a,int c,int f) {}
            public void onTextChanged(CharSequence x,int a,int before,int count) {
                s.draft=x.toString(); if(!store()) composer.setError(tr("Не удалось сохранить черновик"));
            }
            public void afterTextChanged(Editable e) {}
        });
        sendButton=ui.icon(fixed,ReplayUi.Glyph.SEND,tr("Отправить ход"),()->send(s,val(composer)));
        if(lastScene!=null && (scenes.size()>1 || animateNew)) {
            if(animateNew) ui.newProseAccent(lastScene);
            revealResponse(s,scroll,lastScene,previousOffset);
        }
    }
    private void addChatJump(ScrollView panel){
        LinearLayout tools=row(root);tools.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        tools.setPadding(0,0,dp(ReplayUi.CHROME_PADDING),0);
        if(Models.CHATGPT.equals(prefs.getString("provider",Models.DEMO))&&chatGPT.isAuthorized()){
            LinearLayout usage=column();tools.addView(usage,new LinearLayout.LayoutParams(0,-2,1));
            TextView label=ui.text(usage,tr("Используется план ChatGPT"),ReplayUi.LABEL_TEXT,ReplayUi.MUTED);
            label.setPadding(0,dp(3),0,dp(2));
            TextView manage=ui.text(usage,tr("Управление использованием"),ReplayUi.LABEL_TEXT,ReplayUi.TEXT);
            ui.accentText(manage);manage.setGravity(Gravity.CENTER_VERTICAL);manage.setMinHeight(dp(48));
            manage.setFocusable(true);manage.setOnClickListener(v->openOfficialPage(CHATGPT_USAGE));
        }
        ImageButton arrow=ui.icon(tools,ReplayUi.Glyph.SCROLL_DOWN,tr("В конец чата"),22,48,48,()->{
            // An explicit navigation action must not move focus into the prose or hide the keyboard.
            if(panel.canScrollVertically(1)){
                int bottom=Math.max(0,panel.getChildAt(0).getHeight()-panel.getHeight()
                        +panel.getPaddingTop()+panel.getPaddingBottom());
                panel.scrollTo(0,bottom);
            }else if(panel.canScrollVertically(-1))panel.scrollTo(0,0);
        });
        arrow.setTag("chatJump");
        Runnable reflect=()->{
            if(scroll!=panel)return;
            boolean bottom=!panel.canScrollVertically(1);
            boolean canMove=!bottom||panel.canScrollVertically(-1);
            arrow.setEnabled(canMove);arrow.setAlpha(canMove?1f:.38f);
            ui.scrollGlyph(arrow,bottom&&canMove,tr(bottom&&canMove?"В начало чата":"В конец чата"));
        };
        panel.setOnScrollChangeListener((v,x,y,oldX,oldY)->reflect.run());
        panel.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->reflect.run());
        if(panel.getChildCount()>0)panel.getChildAt(0).addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->reflect.run());
        panel.post(reflect);
    }
    private void revealResponse(Story story,ScrollView panel,View response,int previousOffset) {
        panel.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                panel.getViewTreeObserver().removeOnPreDrawListener(this);
                if(current!=story || scroll!=panel || !response.isShown()) return true;
                int maxOffset=Math.max(0,panel.getChildAt(0).getHeight()-panel.getHeight()
                        +panel.getPaddingTop()+panel.getPaddingBottom());
                int target=Math.max(0,Math.min(response.getTop()-dp(12),maxOffset));
                if(previousOffset<0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    panel.scrollTo(0,target);
                    return true;
                }
                panel.scrollTo(0,previousOffset);
                int start=panel.getScrollY();
                if(start==target) return true;
                android.animation.ValueAnimator glide=android.animation.ValueAnimator.ofInt(start,target);
                glide.setDuration(Math.max(320,Math.min(620,Math.round(320f+180f*Math.abs(target-start)/dp(360)))));
                glide.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
                glide.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    private int lastOffset=start;
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                        if(current!=story || scroll!=panel || panel.getScrollY()!=lastOffset) {
                            animation.cancel();
                            return;
                        }
                        panel.scrollTo(0,(Integer)animation.getAnimatedValue());
                        lastOffset=panel.getScrollY();
                    }
                });
                panel.postOnAnimation(()->{
                    if(current==story && scroll==panel && panel.getScrollY()==start) glide.start();
                });
                return true;
            }
        });
    }
    private void chatPending(Story s,boolean waiting) {
        if(current!=s) return;
        WindowInsetsController controls=composer.getWindowInsetsController();
        if(waiting && controls!=null) controls.hide(WindowInsets.Type.ime());
        nextActions.setVisibility(waiting?View.GONE:View.VISIBLE);
        if(chatPostActions!=null) chatPostActions.setVisibility(waiting?View.GONE:View.VISIBLE);
        typing.setVisibility(waiting?View.VISIBLE:View.GONE);
        composer.setEnabled(!waiting); sendButton.setEnabled(!waiting);
        sendButton.setAlpha(waiting?.5f:1f); storySettings.setEnabled(!waiting);
        ScrollView panel=scroll; View target=waiting?typing:nextActions;
        panel.post(()->{
            if(current==s && scroll==panel && target.isShown()) {
                int offset=waiting?target.getBottom():Math.max(0,target.getTop()-dp(40));
                if(android.animation.ValueAnimator.areAnimatorsEnabled()) panel.smoothScrollTo(0,offset);
                else panel.scrollTo(0,offset);
            }
        });
    }
    private void revisionControls(LinearLayout at,View post,Story story,int position) {
        LinearLayout tools=row(at);
        tools.setTag("revisionControlRow");
        if(position==story.turns.size()-1) chatPostActions=tools;
        tools.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        tools.setPadding(0,0,dp(2),0);
        // Keep 48dp touch targets, but put the visual ink towards the owning post.
        // The extra margin belongs below the row, before the next scene or options.
        LinearLayout.LayoutParams spacing=new LinearLayout.LayoutParams(-1,-2);spacing.bottomMargin=dp(ReplayUi.GAP);tools.setLayoutParams(spacing);
        String state=tf("Версия %d из %d",story.revisionIndex(position)+1,story.revisionCount(position));
        if(story.revisionCount(position)>1) post.setStateDescription(state);
        TextView counter=ui.text(tools,state,12,ReplayUi.MUTED);
        counter.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        counter.setPadding(0,0,dp(6),dp(10));
        counter.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        boolean opening=story.turns.get(position).answer().isBlank();
        String refresh=position==story.turns.size()-1?tr("Перегенерировать"):tf("Перегенерировать пост %d",position+1);
        ImageButton regenerate=ui.icon(tools,ReplayUi.Glyph.REGENERATE,refresh,18,48,48,()->regenerate(story,position));
        if(story.revisionCount(position)>=Story.MAX_REVISIONS) {
            regenerate.setEnabled(false); regenerate.setAlpha(.45f);
            regenerate.setTooltipText(tr("Можно хранить до 20 версий последнего поста."));
        }
        ui.icon(tools,ReplayUi.Glyph.BRANCH,position==story.turns.size()-1?tr("Создать ветку"):tf("Создать ветку после поста %d",position+1),18,48,48,()->quickBranch(story,position));
        ui.icon(tools,ReplayUi.Glyph.PENCIL,tf("Редактировать пост %d",position+1),18,48,48,()->editPost(story,position));
        for(int i=1;i<tools.getChildCount();i++)tools.getChildAt(i).setPadding(0,0,0,dp(10));
    }
    private void revisionSwipe(View post,Story story,int position) {
        // Only the newest post pages horizontally. Vertical gestures still scroll the reader.
        View.OnTouchListener watch=new View.OnTouchListener() {
            private float x,y;
            private boolean dragging;
            @Override public boolean onTouch(View v,MotionEvent event) {
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if(busy) return false;
                        x=event.getRawX(); y=event.getRawY(); dragging=false;
                        return v==post;
                    case MotionEvent.ACTION_MOVE:
                        float dx=Math.abs(event.getRawX()-x), dy=Math.abs(event.getRawY()-y);
                        if(!dragging && dx>ViewConfiguration.get(MainActivity.this).getScaledTouchSlop() && dx>dy*1.25f) {
                            dragging=true;
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                            if(v!=post) {
                                MotionEvent cancel=MotionEvent.obtain(event);
                                cancel.setAction(MotionEvent.ACTION_CANCEL);
                                v.onTouchEvent(cancel); cancel.recycle();
                            }
                        }
                        return dragging || v==post;
                    case MotionEvent.ACTION_UP:
                        float shift=event.getRawX()-x, vertical=Math.abs(event.getRawY()-y);
                        boolean horizontal=dragging && Math.abs(shift)>=dp(46) && Math.abs(shift)>vertical*1.25f;
                        boolean handled=dragging || v==post;
                        dragging=false;
                        if(horizontal) chooseRevision(story,position,story.revisionIndex(position)+(shift<0?1:-1));
                        return handled;
                    case MotionEvent.ACTION_CANCEL:
                        dragging=false; return v==post;
                    default: return dragging || v==post;
                }
            }
        };
        post.setOnTouchListener(watch);
        if(post instanceof LinearLayout group && group.getChildCount()>0) group.getChildAt(0).setOnTouchListener(watch);
        // Keep the same operation available to screen readers without adding arrow buttons.
        post.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        post.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host,info);
                var a=android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD;
                var b=android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD;
                if(story.revisionIndex(position)>0) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(a.getId(),tr("Предыдущая версия")));
                if(story.revisionIndex(position)+1<story.revisionCount(position)) info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(b.getId(),tr("Следующая версия")));
            }
            @Override public boolean performAccessibilityAction(View host,int action,Bundle args) {
                if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && story.revisionIndex(position)>0) {
                    chooseRevision(story,position,story.revisionIndex(position)-1); return true;
                }
                if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && story.revisionIndex(position)+1<story.revisionCount(position)) {
                    chooseRevision(story,position,story.revisionIndex(position)+1); return true;
                }
                return super.performAccessibilityAction(host,action,args);
            }
        });
    }
    private void chooseRevision(Story story,int post,int index) {
        if(busy||index<0||index>=story.revisionCount(post)||index==story.revisionIndex(post))return;
        Story.Revisions old=story.revisionAt(post);List<MemoryNote> oldNotes=story.notes;story.selectRevision(post,index);story.invalidatePlotAfter(post);
        if(!store()){story.restoreAt(post,old);story.notes=oldNotes;toast(tr("Версия не сохранилась."));return;} redrawAt(story);
    }
    private void redrawAt(Story story){int offset=scroll.getScrollY();chat(story);ScrollView panel=scroll;panel.post(()->panel.scrollTo(0,offset));}
    private void regenerate(Story story,int post) {
        if(busy||story.revisionCount(post)>=Story.MAX_REVISIONS)return;
        Models.Settings config=active();if(config==null)return;
        Story prefix=story.prefix(post);
        if(Models.previewContext(prefix,prefix.turns.get(prefix.turns.size()-1).answer()).overBudget()){confirmCard(tr("Окно контекста"),tr("Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные."),tr("Память новеллы"),()->storyMemory(story));return;}
        chatPending(story,true);
        launchGeneration(config,()->post==0?models.regenerateOpeningPost(config,prefix):models.regenerate(config,prefix),turn->{
            Story.Revisions old=story.revisionAt(post);List<MemoryNote> oldNotes=story.notes;
            if(!story.addRevision(post,turn)){chatPending(story,false);toast(tr("Такая версия уже есть."));return;}
            story.invalidatePlotAfter(post);
            if(!store()){story.restoreAt(post,old);story.notes=oldNotes;chatPending(story,false);toast(tr("Версия не сохранилась."));return;}
            if(post==story.turns.size()-1)chat(story,true);else redrawAt(story);
        },()->chatPending(story,false));
    }
    private void editPost(Story s,int post){
        if(busy)return;Story.Turn t=s.turns.get(post);
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL));
        ui.title(form,tr("Редактировать пост"),ReplayUi.Heading.NAV);
        EditText action=field(form,tr("Твой ход"),t.answer(),true);if(post==0) action.setVisibility(View.GONE);
        EditText scene=field(form,tr("Текст новеллы"),t.scene(),true);
        ScrollView scrollForm=new ScrollView(this);scrollForm.addView(form);
        AlertDialog dialog=dialogBuilder().setView(scrollForm).create();
        actionRow(form,new Action(tr("Сохранить"),()->{
            if(val(scene).isBlank()){scene.setError(tr("Нужен текст"));return;}
            Story.Revisions old=s.revisionAt(post);List<MemoryNote> oldNotes=s.notes;s.editTurn(post,new Story.Turn(post==0?"":val(action),val(scene),t.options()));s.invalidatePlotAfter(post);
            if(!store()){s.restoreAt(post,old);s.notes=oldNotes;toast(tr("Не сохранилось."));return;}dialog.dismiss();redrawAt(s);
        },true),new Action(tr("Отмена"),dialog::dismiss,false));showCardDialog(dialog);
    }
    private void quickBranch(Story story,int post) {
        if(busy)return;
        Set<String> names=new HashSet<>();stories.forEach(s->names.add(s.title));
        String title=story.title+" · "+tr("ветка"),unique=title;
        for(int i=2;names.contains(unique);i++)unique=title+" "+i;
        String oldFolder=story.folderId;Backlog.Folder created=null;
        if(oldFolder.isBlank()||folders.stream().noneMatch(f->f.id().equals(oldFolder))){created=new Backlog.Folder(UUID.randomUUID().toString(),story.title);folders.add(created);story.folderId=created.id();}
        Story copy=story.branch(UUID.randomUUID().toString(),unique,post+1);stories.add(0,copy);
        if(!store()){stories.remove(copy);story.folderId=oldFolder;folders.remove(created);toast(tr("Ветка не сохранилась."));return;}
        chat(copy);
    }
    private void send(Story s,String answer) {
        if (busy || answer.isBlank()) return;
        if(Models.previewContext(s,answer).overBudget()){confirmCard(tr("Окно контекста"),tr("Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные."),tr("Память новеллы"),()->storyMemory(s));return;}
        Models.Settings c=active(); if(c==null) return;
        String oldDraft=s.draft, text=answer.strip();
        if (!store()) { toast(tr("Черновик не сохранился. Ход не отправлен.")); return; }
        chatPending(s,true);
        launchGeneration(c,()->models.next(c,s,text), turn->{
            String retained=oldDraft.strip().equals(text)?"":oldDraft;
            Story.Revisions revisions=s.revisionSnapshot();
            s.clearRevisions();
            s.turns.add(turn); s.draft=retained;
            if (!store()) {
                s.turns.remove(s.turns.size()-1); s.restoreRevisions(revisions); s.draft=oldDraft;
                chatPending(s,false); toast(tr("Ход не сохранился. Ответ можно повторить.")); return;
            }
            chat(s,true);
        },()->chatPending(s,false));
    }
    private void storyMenu(Story s) {
        String[] options={tr("Редактировать персонажей"),tr("Сеттинг и тон"),tr("Скачать .txt"),tr("Скачать .md"),tr("Экспорт персонажей и сеттинга"),tr("Переместить в папку"),tr("Удалить новеллу"),tr("Акцент новеллы"),tr("Редактор текста"),tr("Память новеллы"),tr("Длина ответа")};
        chooseCard(tr("Настройки новеллы"),options,2,List.of(),-1,true,i->{
            switch(i) {
                case 0 -> editStoryPeople(s);
                case 1 -> editSetting(s);
                case 2 -> exportStory(s,false);
                case 3 -> exportStory(s,true);
                case 4 -> chooseDestination(tr("Персонажи и сеттинг.txt"),"text/plain",s.exportDetails());
                case 5 -> moveStory(s);
                case 6 -> confirmDeleteNovel(s);
                case 7 -> storyAccent(s);
                case 8 -> openStoryEditor(s);
                case 9 -> storyMemory(s);
                case 10 -> editResponseWords(s);
            }
        });
    }
    private List<String> editedPosts(){
        List<String> posts=new ArrayList<>(fullStoryEditors.size());
        for(EditText input:fullStoryEditors)posts.add(input.getText().toString());
        return posts;
    }
    private void closeStoryEditor(Story s){
        if(editorOriginal.equals(editedPosts())){chat(s);return;}
        confirmCard(tr("Закрыть редактор?"),tr("Несохранённые изменения будут потеряны."),tr("Закрыть"),()->chat(s));
    }
    private void openStoryEditor(Story s){
        if(busy)return;
        page("storyEditor",tr("Редактор текста"),null,s.appearance(savedAppearance()));current=s;
        editorOriginal=s.scenes();
        note(body,tr("Редактируй любые посты. Разделительные линии защищены."));
        // The entire novel is still one scrolling document and one save transaction.
        // Each post has its own Editable; divider views have no editable characters.
        LinearLayout document=ui.card(body,true);
        document.setContentDescription(tr("Все посты новеллы"));
        document.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        for(int i=0;i<editorOriginal.size();i++){
            if(i>0){
                View divider=new View(this);
                divider.setTag("storyEditorSeparator");
                divider.setBackgroundColor(ui.color(ReplayUi.MUTED));
                divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                divider.setFocusable(false);divider.setClickable(false);
                LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,Math.max(1,dp(1)));
                line.topMargin=dp(ReplayUi.FIELD_GAP);line.bottomMargin=dp(ReplayUi.FIELD_GAP);
                document.addView(divider,line);
            }
            EditText input=new EditText(this);
            input.setContentDescription(tf("Редактировать пост %d",i+1));
            input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setGravity(Gravity.TOP|Gravity.START);
            input.setText(editorOriginal.get(i));
            ui.edit(input);input.setTypeface(typeface(ReaderFont.choice(prefs)));
            input.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            input.setPadding(0,dp(ReplayUi.ROW_GAP),0,dp(ReplayUi.ROW_GAP));
            document.addView(input,new LinearLayout.LayoutParams(-1,-2));
            fullStoryEditors.add(input);
        }
        // Keep the entire document available for scrolling; a field is focused only
        // when the user chooses the post they want to edit.
        body.setFocusableInTouchMode(true);body.requestFocus();
        actionRow(root,new Action(tr("Отмена"),()->closeStoryEditor(s),false),new Action(tr("Сохранить"),()->{
            List<String> posts=editedPosts();
            for(int i=0;i<posts.size();i++){
                EditText input=fullStoryEditors.get(i);
                if(posts.get(i).isBlank()){
                    input.requestFocus();input.setError(tf("Пост %d не может быть пустым.",i+1));return;
                }
                input.setError(null);
            }
            StoryEditor.Snapshot prior=StoryEditor.snapshot(s);List<MemoryNote> priorNotes=s.notes;String stored=prefs.getString("stories",null);
            try{StoryEditor.applyParts(s,posts);for(int i=0;i<posts.size();i++)if(!posts.get(i).equals(editorOriginal.get(i))){s.invalidatePlotAfter(i);break;}}
            catch(IllegalArgumentException ex){toast(ReplayLocale.error(interfaceLanguage,ex.getMessage()));return;}
            if(!store()){StoryEditor.restore(s,prior);s.notes=priorNotes;SharedPreferences.Editor rollback=prefs.edit();if(stored==null)rollback.remove("stories");else rollback.putString("stories",stored);rollback.commit();toast(tr("История не сохранилась."));return;}
            chat(s);
        },true));
    }
    private void storyAccent(Story s){
        accentEditor(s.accentHue,s.accentBrightness,(h,b)->{
            Double previousHue=s.accentHue,previousBrightness=s.accentBrightness;s.accentHue=h;s.accentBrightness=b;
            if(!store()){s.accentHue=previousHue;s.accentBrightness=previousBrightness;toast(tr("Акцент не сохранился."));return false;}return true;
        },()->redrawAt(s));
    }
    private void accentEditor(Double initialHue,Double initialBrightness,java.util.function.BiFunction<Double,Double,Boolean> commit,Runnable afterSave){
        Appearance shared=savedAppearance(),active=new Appearance(shared.size(),initialHue==null?shared.hue():(int)Math.round(initialHue),initialBrightness==null?shared.brightness():(int)Math.round(initialBrightness),shared.monochrome());
        LinearLayout form=column();form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CHROME_PADDING),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL));
        ui.title(form,tr("Акцент новеллы"),ReplayUi.Heading.NAV);
        note(form,tr("Этот цвет применяется только к данной новелле и её будущим веткам."));
        if(shared.monochrome())note(form,tr("Монохромный режим включён в общих настройках. Оттенок новеллы сохранён, но сейчас применяется только яркость."));
        Switch own=new Switch(this);own.setText(tr("Собственный акцент"));own.setTextColor(ReplayUi.TEXT);
        own.setChecked(initialHue!=null||initialBrightness!=null);form.addView(own);
        TextView hueLabel=note(form,tr("Оттенок акцента"));SeekBar hue=new SeekBar(this);hue.setId(View.generateViewId());hueLabel.setLabelFor(hue.getId());hue.setMax(359);hue.setProgress(active.hue());form.addView(hue);ui.rainbow(hue);LinearLayout paletteRow=ui.paletteSwatches(form);
        TextView brightnessLabel=note(form,tr("Яркость акцента"));SeekBar brightness=new SeekBar(this);brightness.setId(View.generateViewId());brightnessLabel.setLabelFor(brightness.getId());brightness.setMin(10);brightness.setMax(100);brightness.setProgress(active.brightness());form.addView(brightness);
        LinearLayout preview=ui.card(form,false);TextView prose=ui.text(preview,tr("На лестнице тихо отсчитывали шаги."),19,ReplayUi.TEXT);ui.reader(prose);
        TextView swatch=ui.text(preview,tr("Акцент"),15,ReplayUi.INK);swatch.setGravity(Gravity.CENTER);swatch.setMinHeight(dp(44));
        java.util.function.Supplier<Appearance> selection=()->own.isChecked()?new Appearance(shared.size(),hue.getProgress(),brightness.getProgress(),shared.monochrome()):shared;
        Runnable update=()->{
            Appearance a=selection.get();hue.setEnabled(own.isChecked()&&!shared.monochrome());brightness.setEnabled(own.isChecked());
            ui.rainbow(hue,a);ui.switchPalette(own,a);
            hueLabel.setText(tf("Оттенок акцента: %d°",a.hue()));brightnessLabel.setText(tf("Яркость акцента: %d%%",a.brightness()));
            hue.setContentDescription(tf("Оттенок новеллы, %d градусов",a.hue()));brightness.setContentDescription(tf("Яркость новеллы, %d процентов",a.brightness()));
            preview.setBackground(ui.glassPreview(a));
            android.graphics.drawable.GradientDrawable tile=new android.graphics.drawable.GradientDrawable();tile.setCornerRadius(dp(ReplayUi.CONTROL_RADIUS));tile.setColor(a.accent());
            swatch.setBackground(tile);swatch.setTextColor(a.onAccent());
            android.content.res.ColorStateList tint=android.content.res.ColorStateList.valueOf(a.accentOnDark());hue.setThumbTintList(tint);ui.brightnessTrack(brightness,a);brightness.setThumbTintList(tint);ui.updatePalette(paletteRow,a);
        };
        own.setOnCheckedChangeListener((v,checked)->update.run());
        SeekBar.OnSeekBarChangeListener changes=new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar s,int progress,boolean user){update.run();}public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}};
        hue.setOnSeekBarChangeListener(changes);brightness.setOnSeekBarChangeListener(changes);update.run();
        ScrollView panel=new ScrollView(this);panel.addView(form);AlertDialog dialog=dialogBuilder().setView(panel).create();
        actionRow(form,new Action(tr("Сохранить"),()->{
            Double h=own.isChecked()?(double)hue.getProgress():null,b=own.isChecked()?(double)brightness.getProgress():null;
            if(!commit.apply(h,b))return;dialog.dismiss();afterSave.run();
        },true),new Action(tr("Отмена"),dialog::dismiss,false));showCardDialog(dialog);
    }
    private void confirmDeleteNovel(Story selected) {
        if(busy) return;
        String id=selected.id;
        confirmCard(tr("Удалить новеллу?"), tf("«%s» будет удалена с устройства. Это нельзя отменить. Другие новеллы, отдельные ветки, персонажи в библиотеке и сохранённые файлы останутся.",selected.title),
                tr("Удалить"),()->deleteNovel(id));
    }
    private void deleteNovel(String id) {
        if(busy || damaged) return;
        int index=-1;
        for(int i=0;i<stories.size();i++) if(stories.get(i).id.equals(id)) { index=i; break; }
        if(index<0) { home(); return; }
        JSONArray surviving=new JSONArray();
        for(int i=0;i<stories.size();i++) if(i!=index) surviving.put(stories.get(i).json());
        String oldStories=prefs.getString("stories",null);
        String oldResume=prefs.getString("ui.resume",null);
        boolean clearResume=id.equals(oldResume);
        SharedPreferences.Editor change=prefs.edit().putString("stories",surviving.toString());
        if(clearResume) change.remove("ui.resume");
        if(!change.commit()) {
            // A failed disk commit can already have updated the in-memory preference cache.
            SharedPreferences.Editor rollback=prefs.edit();
            if(oldStories==null) rollback.remove("stories"); else rollback.putString("stories",oldStories);
            if(clearResume) rollback.putString("ui.resume",oldResume);
            rollback.commit();
            toast(tr("Не удалось удалить новеллу. Она осталась в библиотеке."));
            return;
        }
        stories.remove(index);
        home();
        toast(tr("Новелла удалена."));
    }
    private void editStoryPeople(Story s) {
        String[] names=s.people.stream().map(Story.Person::name).toArray(String[]::new);
        chooseCard(tr("Персонажи этой новеллы"),names,2,s.people,s.player,false,i->editStoryPerson(s,i));
    }
    private void editStoryPerson(Story s,int index) {
        Story.Person old=s.people.get(index);
        personDialog(tr("Карточка в этой новелле"),tr("Сохранить"),old,changed->{
            List<MemoryNote> priorNotes=s.notes;s.replacePerson(index,changed);s.snapshotMemory(notesLibrary);
            if(!store()) { s.replacePerson(index,old);s.notes=priorNotes; toast(tr("Карточка не сохранилась.")); }
            else toast(tr("Изменения применятся к следующим ходам."));
            chat(s);
        });
    }
    private void exportStory(Story s,boolean markdown) {
        String title=s.title.replace('/','_').replace('\\','_');
        String content=markdown?s.exportMarkdown():s.exportText();
        chooseDestination(title+(markdown?".md":".txt"),markdown?"text/markdown":"text/plain",content);
    }
    private void chooseDestination(String filename,String mime,String contents) {
        File staged = new File(getCacheDir(),"pending-share");
        try (FileOutputStream out = new FileOutputStream(staged)) {
            out.write(contents.getBytes(StandardCharsets.UTF_8));
            pendingExport=staged;
        } catch (IOException e) { staged.delete(); pendingExport=null; toast(tr("Не удалось подготовить файл.")); return; }
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        i.putExtra(Intent.EXTRA_TITLE,filename);
        try { startActivityForResult(i,EXPORT); }
        catch (android.content.ActivityNotFoundException e) { staged.delete(); pendingExport=null; toast(tr("Нет приложения для сохранения файла.")); }
    }
    private void backupHelp() {
        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
        ui.title(form,tr("Что входит в копию?"),ReplayUi.Heading.NAV);
        note(form,tr("В файл входят новеллы, ходы, карточки и заметки. API-ключи и настройки моделей не сохраняются. Это ручной перенос: Replay сам не отправляет файл в облако. Файл не зашифрован."));
        AlertDialog d=dialogBuilder().setView(form).create();
        ui.button(form,tr("Понятно"),d::dismiss,true);
        showCardDialog(d);
    }
    private void writeBackup() {
        confirmCard(tr("Сохранить резервную копию?"),tr("Резервная копия — незашифрованный JSON с новеллами, персонажами, изображениями и заметками, включая авторские. Ключи и сеансы не входят в неё. Выбирай только доверенное место хранения."),tr("Сделать резервную копию"),this::prepareBackup);
    }
    private void prepareBackup() {
        String json=Backlog.backup(stories,library,settingsLibrary,folders,notesLibrary).toString();
        if(json.getBytes(StandardCharsets.UTF_8).length>BACKUP_LIMIT) {
            toast(tr("Копия превышает 12 МБ.")); return;
        }
        chooseDestination("Replay-backup.json","application/json",json);
    }
    private void openBackup() {
        Intent open=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        open.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"});
        try { startActivityForResult(open,IMPORT); }
        catch(android.content.ActivityNotFoundException e) { toast(tr("Нет приложения для выбора файла.")); }
    }
    private Backlog.Backup readBackup(android.net.Uri uri) throws Exception {
        try (InputStream in=getContentResolver().openInputStream(uri); ByteArrayOutputStream data=new ByteArrayOutputStream()) {
            if (in==null) throw new IOException(tr("Не удалось открыть файл."));
            byte[] buf=new byte[8192]; int n;
            while((n=in.read(buf))!=-1) {
                if(data.size()+n>BACKUP_LIMIT) throw new IOException(tr("Копия превышает 12 МБ."));
                data.write(buf,0,n);
            }
            try { return Backlog.readBackup(new JSONObject(JsonGuard.object(new String(data.toByteArray(),StandardCharsets.UTF_8),BACKUP_LIMIT))); }
            catch (JSONException | IllegalArgumentException e) { throw new IOException(tr("Не удалось прочитать копию Replay.")); }
        }
    }
    private void confirmImport(Backlog.Backup backup) {
        Set<String> seen = new HashSet<>();
        stories.forEach(s->seen.add(s.id));
        List<Story> addStories=backup.stories().stream().filter(s->seen.add(s.id)).collect(java.util.stream.Collectors.toList());
        Set<String> existing=new HashSet<>();library.forEach(p->existing.add(p.id()));
        List<Story.Person> addPeople=backup.library().stream().filter(p->existing.add(p.id())).collect(java.util.stream.Collectors.toList());
        List<Backlog.Setting> addSettings=backup.settingsLibrary().stream().filter(x->settingsLibrary.stream().noneMatch(y->y.id().equals(x.id()))).toList();
        List<Backlog.Folder> addFolders=backup.folders().stream().filter(x->folders.stream().noneMatch(y->y.id().equals(x.id()))).toList();
        List<MemoryNote> addNotes=backup.notesLibrary().stream().filter(x->notesLibrary.stream().noneMatch(y->y.id().equals(x.id()))).toList();
        if(addStories.isEmpty() && addPeople.isEmpty() && addSettings.isEmpty() && addFolders.isEmpty() && addNotes.isEmpty()) { toast(tr("Новых записей в копии нет.")); return; }
        confirmCard(tr("Импортировать копию?"),
                tf("Добавятся новеллы: %d, карточки: %d, заметки: %d. Уже существующие записи не заменяются.",addStories.size(),addPeople.size(),addNotes.size()),tr("Добавить"),()-> {
                    int oldStories=stories.size(), oldPeople=library.size();
                    stories.addAll(addStories); library.addAll(addPeople);settingsLibrary.addAll(addSettings);folders.addAll(addFolders);notesLibrary.addAll(addNotes);
                    if(!store()) {
                        stories.subList(oldStories,stories.size()).clear(); library.subList(oldPeople,library.size()).clear();settingsLibrary.removeAll(addSettings);folders.removeAll(addFolders);notesLibrary.removeAll(addNotes);
                        toast(tr("Записи не удалось сохранить."));
                    } else { home(); toast(tr("Копия импортирована.")); }
                });
    }
    static boolean safeDocumentUri(android.net.Uri uri) {
        return uri!=null && "content".equals(uri.getScheme()) && uri.getAuthority()!=null && !uri.getAuthority().isBlank();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==FONT) {
            if(result==RESULT_OK && data!=null && safeDocumentUri(data.getData())) importReaderFont(data.getData());
            return;
        }
        if(request==PHOTO) {
            Consumer<android.net.Uri> callback=pendingPhoto; pendingPhoto=null;
            if(callback!=null && result==RESULT_OK && data!=null && safeDocumentUri(data.getData())) callback.accept(data.getData());
            return;
        }
        if(request==IMPORT && result==RESULT_OK && data!=null && safeDocumentUri(data.getData())) {
            android.net.Uri uri=data.getData();
            run(tr("Читаю копию…"),()->readBackup(uri),this::confirmImport);
            return;
        }
        if (request!=EXPORT) return;
        File staged=pendingExport; pendingExport=null;
        if(staged==null) return;
        try {
            if (result!=RESULT_OK || data==null || !safeDocumentUri(data.getData())) return;
            try (InputStream in = new FileInputStream(staged);
                 OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")) {
                if(out==null) throw new IOException();
                in.transferTo(out); toast(tr("Файл сохранён."));
            }
        } catch(Exception e) { toast(tr("Не удалось записать файл.")); }
        finally { staged.delete(); }
    }
    private ProgressDialog progress;
    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        if(busy) return;
        ProgressDialog dialog=new ProgressDialog(this,dialogTheme());
        dialog.setMessage(message); dialog.setCancelable(false); dialog.show(); progress=dialog;
        launch(work,result->{dialog.dismiss(); progress=null; done.accept(result);},
                ()->{dialog.dismiss(); progress=null;});
    }
    private <T> void runGeneration(Models.Settings config,String message,Callable<T> work,Consumer<T> done){
        if(busy)return;ProgressDialog dialog=new ProgressDialog(this,dialogTheme());dialog.setMessage(message);dialog.setCancelable(false);dialog.show();progress=dialog;
        launchGeneration(config,work,result->{dialog.dismiss();progress=null;done.accept(result);},()->{dialog.dismiss();progress=null;});
    }
    private boolean unchangedGenerationSelection(Models.Settings original) {
        try {
            String provider=prefs.getString("provider",Models.DEMO);
            if(!original.provider().equals(provider))return false;
            if(Models.DEMO.equals(provider))return true;
            return original.model().equals(prefs.getString("model."+provider,defaultModel(provider))) &&
                    original.key().equals(vault.read(provider));
        }catch(Exception unavailable){return false;}
    }
    private static boolean retryableGenerationFailure(Throwable error) {
        // Only a pre-connect failure or a syntactically invalid generated result merits the requested single retry.
        // Auth, billing, limits, timeout after sending and other uncertain delivery outcomes require manual retry.
        return error instanceof java.net.UnknownHostException || error instanceof java.net.ConnectException ||
                error instanceof JSONException || error instanceof IllegalArgumentException;
    }
    private void finishGenerationLease(){
        GenerationService.end(generationLease);
        generationLease=0;
    }
    private <T> void launchGeneration(Models.Settings config,Callable<T> work,Consumer<T> done,Runnable failed){
        boolean chatGPTProvider=Models.CHATGPT.equals(config.provider());
        if(!Models.DEMO.equals(config.provider())){
            generationLease=GenerationService.begin(this);
            if(generationLease==0){
                failed.run();
                toast(tr("Не удалось запустить фоновую генерацию. Открой Replay и повтори ход."));
                return;
            }
        }
        Consumer<T> complete=result->{try{done.accept(result);}finally{finishGenerationLease();}};
        Runnable fail=()->{try{failed.run();}finally{finishGenerationLease();}};
        launchWithError(work,complete,error->{
            if(chatGPTProvider || !retryableGenerationFailure(error) || !unchangedGenerationSelection(config)){fail.run();return;}
            toast(tr("Ошибка генерации. Повторяю один раз…"));
            // Retain the same user-initiated foreground lease during the single
            // allowed retry; do not start a new service once the app is hidden.
            busy=true;
            new Handler(Looper.getMainLooper()).post(()->{
                if(!isDestroyed()&&!isFinishing()&&unchangedGenerationSelection(config))launch(work,complete,fail);
                else {busy=false;fail.run();}
            });
        });
    }
    private <T> void launch(Callable<T> work, Consumer<T> done, Runnable failed) {launchWithError(work,done,error->failed.run());}
    private <T> void launchWithError(Callable<T> work, Consumer<T> done, Consumer<Throwable> failed) {
        busy=true;
        worker.execute(()->{
            T result=null; Throwable error=null;
            try { result=work.call(); }
            catch(Exception e) { error=e; }
            catch(LinkageError e) {
                // Class loading/initialization failures on the worker must not close a user's draft.
                android.util.Log.e("Replay","Background operation could not initialize",e);
                error=e;
            }
            T finalResult=result; Throwable finalError=error;
            runOnUiThread(()->{
                if(isDestroyed() || isFinishing()) return;
                busy=false;
                if(finalError==null) { done.accept(finalResult); return; }
                failed.accept(finalError);
                if(finalError instanceof ChatGPTSession.Failure planError){
                    if(planError.httpStatus()==429||"subscription_sharing_usage_limit_exceeded".equals(planError.code()))showChatGPTLimit();
                    else if(Set.of("stream_incomplete","invalid_response","stream_malformed","stream_no_text","stream_refusal","stream_failed","response_incomplete","stream_timeout","story_json_invalid","response_too_large").contains(planError.code())){
                        String detail=tr(switch(planError.code()){
                            case "stream_malformed" -> "Не удалось прочитать поток ChatGPT.";
                            case "response_too_large" -> "Превышен технический предел размера сетевого ответа. Это не ограничение слов.";
                            case "stream_no_text" -> "ChatGPT завершил запрос без текста.";
                            case "stream_refusal" -> "Модель не предоставила ответ.";
                            case "stream_timeout" -> "Поток ChatGPT не завершился вовремя.";
                            case "response_incomplete","stream_failed" -> "ChatGPT сообщил, что генерация не завершена.";
                            case "story_json_invalid" -> "Модель ответила, но не вернула корректный JSON новеллы.";
                            default -> "Поток ChatGPT оборвался до завершения.";
                        });
                        String diagnostic=planError.code()+(planError.httpStatus()>0?" · HTTP "+planError.httpStatus():"")+(planError.requestId().isEmpty()?"":"\n"+planError.requestId());
                        LinearLayout form=column(); form.setPadding(dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_VERTICAL),dp(ReplayUi.DIALOG_PADDING),dp(ReplayUi.CARD_PADDING));
                        ui.title(form,tr("Ошибка ChatGPT"),ReplayUi.Heading.NAV);
                        note(form,detail);
                        note(form,diagnostic);
                        AlertDialog dialog=dialogBuilder().setView(form).create();
                        ui.button(form,tr("Закрыть"),dialog::dismiss,true);
                        showCardDialog(dialog);
                    } else toast(tr(switch(String.valueOf(planError.code())){
                        case "not_connected","invalid_grant","authorization_expired","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused" -> "Войди в ChatGPT заново.";
                        case "plan_not_granted","chatpass_v2_scope_not_authorized","chatpass_v2_invalid_authorization_context" -> "Проверь разрешение на использование плана ChatGPT в настройках Replay и подключи его заново.";
                        case "subscription_sharing_user_not_eligible" -> "Использование плана ChatGPT недоступно для этого аккаунта или рабочего пространства.";
                        case "subscription_sharing_usage_unavailable","subscription_sharing_user_unavailable" -> "Использование плана ChatGPT временно недоступно. Попробуй позже.";
                        case "refresh_not_ready" -> "Обновление сеанса ChatGPT ещё не завершено. Попробуй позже.";
                        case "connection_busy" -> "Дождись завершения текущего запроса ChatGPT и повтори позже.";
                        case "subscription_sharing_unsupported_capability" -> "Эта возможность ChatGPT недоступна для Replay. Проверь выбранную модель.";
                        case "subscription_sharing_route_not_supported" -> "Этот маршрут ChatGPT не поддерживается. Проверь версию Replay.";
                        case "subscription_sharing_invalid_user" -> "Проверь выбранный аккаунт и разрешения ChatGPT.";
                        case "model_required","model_not_available" -> "Выбери доступную модель ChatGPT в настройках.";
                        case "authorization_cancelled" -> "Вход в ChatGPT отменён.";
                        case "authorization_failed","invalid_identity" -> "Не удалось подтвердить вход в ChatGPT.";
                        case "network_error" -> "Не удалось подключиться. Проверь интернет.";
                        case "storage_error" -> "Не удалось сохранить сеанс ChatGPT.";
                        case "stream_incomplete","invalid_response" -> "Ответ ChatGPT не завершён или не подошёл по формату.";
                        default -> switch(planError.httpStatus()){
                            case 401,403 -> "Проверь выбранный аккаунт и разрешения ChatGPT.";
                            case 503 -> "Использование плана ChatGPT временно недоступно. Попробуй позже.";
                            default -> "Не удалось выполнить запрос ChatGPT. Проверь подключение и разрешения.";
                        };
                    }));
                }
                else if(finalError instanceof MemoryContext.BudgetException)toast(tr("Обязательный контекст не помещается. Увеличь окно контекста или сократи вводные и резерв ответа."));
                else if(finalError instanceof SocketTimeoutException) toast(tr("Модель не ответила вовремя. Можно повторить."));
                else if(finalError instanceof java.net.UnknownHostException || finalError instanceof java.net.ConnectException)
                    toast(tr("Не удалось подключиться. Проверь интернет."));
                else if(finalError instanceof android.graphics.ImageDecoder.DecodeException)
                    toast(tr("Не удалось открыть фото. Попробуй другое изображение."));
                else if(finalError instanceof JSONException || finalError instanceof IllegalArgumentException)
                    toast(tr("Ответ модели не подошёл по формату. Можно повторить."));
                else if(finalError.getClass()==IOException.class && finalError.getMessage()!=null) toast(ReplayLocale.error(interfaceLanguage,finalError.getMessage()));
                else toast(tr("Не удалось выполнить запрос. Можно повторить."));
            });
        });
    }
}
