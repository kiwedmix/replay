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
    private static final int EXPORT = 3, IMPORT = 4, PHOTO = 5;
    private static final int BACKUP_LIMIT = 12 * 1024 * 1024;
    private static final String[] PROVIDERS = {Models.DEMO, Models.GROQ, Models.ROUTER, Models.GEMINI};
    private final ArrayList<Story> stories = new ArrayList<>();
    private final ArrayList<Story.Person> library = new ArrayList<>();
    private final Models models = new Models();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Vault vault;
    private ReplayUi ui;
    private LinearLayout root, body;
    private ScrollView scroll;
    private EditText composer;
    private Story current;
    private File pendingExport;
    private Consumer<android.net.Uri> pendingPhoto;
    private LinearLayout nextActions, typing;
    private View sendButton, storySettings;
    private boolean busy, damaged;
    private String screen = "home";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("replay", MODE_PRIVATE);
        ui = new ReplayUi(this, savedAppearance());
        vault = new Vault(prefs);
        try {
            JSONArray a = new JSONArray(prefs.getString("stories", "[]"));
            JSONArray b = new JSONArray(prefs.getString("library", "[]"));
            for (int i=0; i<a.length(); i++) stories.add(Story.read(a.getJSONObject(i)));
            for (int i=0; i<b.length(); i++) library.add(Story.Person.read(b.getJSONObject(i)));
        } catch (Exception e) { damaged = true; }
        File staged = new File(getCacheDir(), "pending-share");
        if (staged.isFile()) pendingExport = staged;
        String id = state == null ? "" : state.getString("story", "");
        Story saved = stories.stream().filter(s -> s.id.equals(id)).findFirst().orElse(null);
        if (saved != null && !damaged) chat(saved); else home();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        if (current != null) out.putString("story", current.id);
        super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy() {
        if(progress!=null) progress.dismiss();
        worker.shutdownNow(); super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (busy) { toast("Дождись ответа."); return; }
        if (!"home".equals(screen)) home(); else super.onBackPressed();
    }
    private boolean store() {
        if (damaged) return false;
        JSONArray a = new JSONArray(), b = new JSONArray();
        stories.forEach(s -> a.put(s.json())); library.forEach(p -> b.put(p.json()));
        return prefs.edit().putString("stories", a.toString()).putString("library", b.toString()).commit();
    }
    private int dp(int d) { return Math.round(d * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row(LinearLayout at) { LinearLayout l = new LinearLayout(this); at.addView(l); return l; }
    private void page(String id, String title) {
        screen = id; composer = null; current = null;
        nextActions = typing = null; sendButton = storySettings = null;
        FrameLayout canvas = new FrameLayout(this);
        canvas.setBackgroundColor(ReplayUi.BG);
        root = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int max = Math.min(MeasureSpec.getSize(width), dp(680));
                super.onMeasure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY), height);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16),dp(6),dp(16),0);
        canvas.addView(root,new FrameLayout.LayoutParams(-1,-1,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        setContentView(canvas);
        LinearLayout bar = row(root); bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,0,dp(9));
        boolean tab=id.equals("home") || id.equals("people");
        if (!tab) button(bar, "Назад", this::onBackPressed);
        TextView heading = new TextView(this);
        heading.setText(id.equals("home") ? "Replay" : title); ui.resizeText(heading,id.equals("home")?27:21);
        heading.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        heading.setTextColor(ReplayUi.TEXT); heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        if (id.equals("home")) ui.wordmark(heading);
        heading.setSingleLine(true); heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setPadding(dp(tab?0:8),dp(7),dp(8),dp(8));
        bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body = column(); body.setPadding(0,dp(4),0,dp(12)); scroll.addView(body);
    }
    private TextView label(LinearLayout at,String text) {
        TextView v=ui.text(at,text,16,ReplayUi.TEXT);
        v.setPadding(0,dp(5),0,dp(6)); return v;
    }
    private TextView note(LinearLayout at,String text) {
        TextView v=ui.text(at,text,14,ReplayUi.MUTED);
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
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(8); at.addView(v,lp);
        return v;
    }
    private String val(EditText v) { return v.getText().toString().strip(); }
    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    private AlertDialog.Builder dialogBuilder() { return new AlertDialog.Builder(this,R.style.ReplayDialog); }
    private void showCardDialog(AlertDialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        if(window!=null) {
            android.graphics.drawable.InsetDrawable background =
                    new android.graphics.drawable.InsetDrawable(ui.dialogSurface(),dp(12));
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
            lp.rightMargin=i==actions.length-1?0:dp(6);
            button.setLayoutParams(lp);
        }
    }
    private void confirmCard(String title,String message,String action,Runnable accept) {
        LinearLayout form=column(); form.setPadding(dp(20),dp(14),dp(20),dp(15));
        ui.title(form,title,21); note(form,message);
        AlertDialog d=dialogBuilder().setView(form).create();
        actionRow(form,new Action(action,()->{d.dismiss(); accept.run();},true),new Action("Отмена",d::dismiss,false));
        showCardDialog(d);
    }
    private void chooseCard(String title,String[] entries,java.util.function.IntConsumer choose) {
        chooseCard(title,entries,2,List.of(),choose);
    }
    private void chooseCard(String title,String[] entries,int columns,List<Story.Person> portraits,
                            java.util.function.IntConsumer choose) {
        LinearLayout form=column(); form.setPadding(dp(20),dp(14),dp(20),dp(15));
        ui.title(form,title,21);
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
                    LinearLayout tile=ui.card(cells,true);
                    tile.setGravity(Gravity.CENTER_HORIZONTAL);
                    tile.setPadding(dp(7),dp(8),dp(7),dp(5));
                    ui.avatar(tile,person,42);
                    TextView name=label(tile,entries[index]); name.setGravity(Gravity.CENTER);
                    name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
                    tile.setContentDescription("Карточка персонажа: "+person.name());
                    tile.setFocusable(true);
                    tile.setOnClickListener(v->{d.dismiss(); choose.accept(index);});
                    cell=tile;
                } else {
                    cell=ui.equalButton(cells,entries[index],()->{d.dismiss(); choose.accept(index);},false);
                }
                LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)cell.getLayoutParams();
                lp.width=0; lp.weight=1; lp.rightMargin=j==columns-1?0:dp(6); lp.bottomMargin=0;
                cell.setLayoutParams(lp);
            }
        }
        button(form,"Закрыть",d::dismiss); showCardDialog(d);
    }
    private void nav(String selected) {
        LinearLayout nav=row(root); nav.setPadding(0,dp(7),0,dp(9)); nav.setGravity(Gravity.CENTER_VERTICAL);
        for(String route:List.of("Новеллы","Персонажи","Настройки")) {
            Runnable go=switch(route) { case "Персонажи" -> this::people;case "Настройки" -> this::settings; default -> this::home; };
            Button b=ui.equalButton(nav,route,go,route.equals(selected));
            b.setSelected(route.equals(selected));
            if(route.equals(selected)) b.setStateDescription("Открытый раздел");
        }
    }
    private void home() {
        page("home","Replay");
        if(damaged) { label(body,"Не удалось прочитать локальные данные. Запись отключена, чтобы не потерять файлы."); return; }
        LinearLayout hero=ui.card(body,false); hero.setBackground(ui.deck());
        hero.setMinimumHeight(dp(171));
        ui.eyebrow(hero,"ЛИЧНАЯ БИБЛИОТЕКА");
        ui.title(hero,"Начать новую новеллу",28);
        note(hero,"Начни историю. Мир ответит на твой ход.");
        ui.button(hero,"первый штрих",this::setup,true);
        TextView shelf=ui.title(body,"Мои новеллы",24); ui.wordmark(shelf);
        shelf.setPadding(0,dp(4),0,dp(11));
        String resume=prefs.getString("ui.resume","");
        ArrayList<Story> ordered=new ArrayList<>(stories);
        for(int i=0;i<ordered.size();i++) if(ordered.get(i).id.equals(resume)) {
            ordered.add(0,ordered.remove(i)); break;
        }
        if(ordered.isEmpty()) { emptyState("Здесь пока тихо."); }
        else for(int i=0;i<ordered.size();i+=2) {
            LinearLayout cards=row(body);
            cards.setPadding(0,0,0,dp(10));
            Story first=ordered.get(i);
            storyCard(cards,first,i==0);
            Space gap=new Space(this); cards.addView(gap,new LinearLayout.LayoutParams(dp(10),1));
            if(i+1<ordered.size()) storyCard(cards,ordered.get(i+1),false);
            else cards.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1));
        }
        nav("Новеллы");
    }
    private void emptyState(String text) {
        TextView empty=note(body,text);
        empty.setPadding(dp(2),dp(13),0,dp(12));
    }
    private void storyCard(LinearLayout at,Story s,boolean recent) {
        FrameLayout tile=ui.novelTile(at);
        LinearLayout card=column(); tile.addView(card,new FrameLayout.LayoutParams(-1,-1));
        TextView title=ui.title(card,s.title,19);
        title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
        String role=s.people.get(s.player).name();
        int turns=Math.max(0,s.turns.size()-1);
        TextView meta=ui.text(card,(s.era.isBlank()?role:s.era+" · "+role)+"\nХодов: "+turns,12,ReplayUi.MUTED);
        meta.setMaxLines(2); meta.setEllipsize(TextUtils.TruncateAt.END);
        if(!s.turns.isEmpty()) {
            List<String> scenes=s.scenes();
            String preview=scenes.get(scenes.size()-1).replace((char)10,' ').strip();
            TextView excerpt=ui.text(card,preview,13,ReplayUi.MUTED);
            excerpt.setMaxLines(2); excerpt.setEllipsize(TextUtils.TruncateAt.END);
            excerpt.setPadding(0,dp(3),0,0);
        }
        card.addView(new Space(this),new LinearLayout.LayoutParams(1,0,1));
        button(card,recent?"Продолжить":"Открыть",()->chat(s));
    }
    private void people() {
        page("people", "Персонажи");
        ui.button(body, "Новый персонаж", () -> personDialog(p -> {
            library.add(p);
            if (!store()) { library.remove(p); toast("Не удалось сохранить персонажа."); }
            people();
        }),true);
        if (library.isEmpty()) emptyState("Пока нет персонажей.");
        for (int i=0; i<library.size(); i++) {
            int index = i;
            Story.Person p = library.get(i);
            LinearLayout card=ui.card(body,false);
            LinearLayout header=row(card); header.setGravity(Gravity.CENTER_VERTICAL);
            ui.avatar(header,p,46);
            LinearLayout nameSpace=column(); header.addView(nameSpace,new LinearLayout.LayoutParams(0,-2,1));
            ui.title(nameSpace,p.name(),21);
            String details=String.join(" · ",java.util.stream.Stream.of(p.age(),p.job()).filter(x->!x.isBlank()).toArray(String[]::new));
            if(!details.isBlank()) note(card,details);
            if(!p.description().isBlank()) label(card,p.description());
            button(card,"Редактировать",()->personDialog("Карточка персонажа","Сохранить",p,edited->{
                library.set(index,edited);
                if(!store()) { library.set(index,p); toast("Карточка не сохранилась."); }
                people();
            }));
            button(card,"Удалить",()->deleteFromLibrary(index,p));
        }
        nav("Персонажи");
    }
    private void deleteFromLibrary(int index, Story.Person p) {
        confirmCard("Удалить карточку?", "Персонаж исчезнет из библиотеки. В уже созданных новеллах карточка останется.",
                "Удалить",()->{
                    library.remove(index);
                    if (!store()) { library.add(index,p); toast("Не удалось удалить карточку."); }
                    people();
                });
    }
    private void personDialog(Consumer<Story.Person> accept) {
        personDialog("Карточка персонажа", "Добавить", new Story.Person("","","",""), accept);
    }
    private void personDialog(String title,String submit,Story.Person initial,Consumer<Story.Person> accept) {
        LinearLayout form = column(); form.setPadding(dp(18),dp(13),dp(18),dp(15));
        ui.title(form,title,21);
        LinearLayout photo=row(form); photo.setGravity(Gravity.TOP);
        FrameLayout picture=new FrameLayout(this) {
            @Override protected void onMeasure(int width,int height) {
                int size=Math.min(dp(151),MeasureSpec.getSize(width));
                super.onMeasure(MeasureSpec.makeMeasureSpec(size,MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(size,MeasureSpec.EXACTLY));
            }
        };
        LinearLayout.LayoutParams pictureParams=new LinearLayout.LayoutParams(0,-2,.83f);
        pictureParams.rightMargin=dp(12); pictureParams.topMargin=dp(13); photo.addView(picture,pictureParams);
        LinearLayout identity=column(); photo.addView(identity,new LinearLayout.LayoutParams(0,-2,1.17f));
        EditText name=field(identity,"Имя",initial.name(),false,"Например, Мира Вейл"),
                age=field(identity,"Возраст",initial.age(),false,"Например, 29"),
                job=field(identity,"Профессия",initial.job(),false,"Например, архивист"),
                notes=field(form,"Описание",initial.description(),true,"Вставь или напиши описание и характер");
        notes.setMinLines(4);
        String[] avatar={initial.avatar()}, previousAnalysis={initial.traits()};
        java.util.function.Supplier<Story.Person> snapshot=()->new Story.Person(val(name),val(age),val(job),
                Story.Person.sourceDescription(notes.getText().toString(),previousAnalysis[0]),"",avatar[0]);
        Runnable preview=()->{
            ui.fillAvatar(picture,snapshot.get(),40);
            TextView mark=new TextView(this);
            mark.setText(avatar[0].isBlank()?"+":"✎"); mark.setGravity(Gravity.CENTER);
            mark.setTextColor(ReplayUi.TEXT); mark.setBackgroundColor(0xe0212121);
            FrameLayout.LayoutParams markSize=new FrameLayout.LayoutParams(dp(29),dp(27),Gravity.BOTTOM|Gravity.RIGHT);
            picture.addView(mark,markSize);
            picture.setContentDescription(avatar[0].isBlank()?"Добавить фото персонажа":"Заменить фото персонажа");
            picture.setTooltipText(avatar[0].isBlank()?"Нажми, чтобы добавить фото":"Нажми, чтобы заменить; удерживай для удаления");
        };
        ScrollView wrap = new ScrollView(this); wrap.addView(form);
        AlertDialog d = dialogBuilder().setView(wrap).create();
        picture.setFocusable(true);
        picture.setOnClickListener(v->{
            pendingPhoto=uri->run("Готовлю аватарку…",()->Avatar.fromPhoto(getContentResolver(),uri),value->{
                if(!d.isShowing()) return;
                avatar[0]=value; preview.run();
            });
            try { startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"),PHOTO); }
            catch(ActivityNotFoundException ex) {
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),PHOTO); }
                catch(ActivityNotFoundException unavailable) { pendingPhoto=null; toast("Не удалось открыть выбор фото."); }
            }
        });
        picture.setOnLongClickListener(v->{
            if(avatar[0].isBlank()) return false;
            PopupMenu actions=new PopupMenu(this,picture);
            actions.getMenu().add("Убрать фото");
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
        button(form,"Проанализировать текст", () -> {
            Story.Person card=snapshot.get();
            if(card.notes().isBlank()) { notes.setError("Вставь описание персонажа"); return; }
            Models.Settings config=active();
            if(config==null) return;
            run("Анализирую персонажа…",()->models.analyzeCard(config,card),parsed->{
                if(!d.isShowing()) return;
                if(val(name).isBlank() && !parsed.name().isBlank()) name.setText(parsed.name());
                if(val(age).isBlank() && !parsed.age().isBlank()) age.setText(parsed.age());
                if(val(job).isBlank() && !parsed.job().isBlank()) job.setText(parsed.job());
                previousAnalysis[0]=parsed.traits();
                notes.setText(Story.Person.mergeDescription(parsed.notes(),parsed.traits()));
                preview.run();
            });
        });
        actionRow(form,new Action(submit,()->{
            Story.Person card=snapshot.get();
            if(card.name().isBlank()) { name.setError("Укажи имя"); return; }
            String text=notes.getText().toString();
            String analysis=card.notes().equals(text)?"":previousAnalysis[0];
            d.dismiss();
            accept.accept(new Story.Person(card.name(),card.age(),card.job(),card.notes(),analysis,card.avatar()));
        },true),new Action("Отмена",d::dismiss,false));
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
    private static String example(int field,int seed) {
        return "Например, "+SETUP_EXAMPLES[field][Math.floorMod(seed+field,5)];
    }
    private void setup() {
        page("setup", "Новая новелла");
        ArrayList<Story.Person> cast = new ArrayList<>();
        int sample=new Random().nextInt(5);
        LinearLayout identity = ui.card(body,false);
        ui.eyebrow(identity,"01 / НАЗВАНИЕ");
        EditText title=field(identity,"Название новеллы","",false,example(0,sample));
        LinearLayout characters=ui.card(body,false);
        ui.eyebrow(characters,"02 / ПЕРСОНАЖИ");
        note(characters,"Активный персонаж");
        Spinner player=new Spinner(this); ui.spinner(player); characters.addView(player);
        HorizontalScrollView carousel=new HorizontalScrollView(this);
        carousel.setHorizontalScrollBarEnabled(false);
        LinearLayout tiles=new LinearLayout(this); tiles.setPadding(0,dp(9),0,dp(4));
        carousel.addView(tiles); characters.addView(carousel,new LinearLayout.LayoutParams(-1,-2));
        java.util.function.IntSupplier picked=()->player.getSelectedItemPosition()-1;
        class CastEditor {
            void refresh(int keep) {
                ArrayList<String> names=new ArrayList<>(); names.add("Не выбран");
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
                    TextView name=ui.title(tile,p.name(),16);
                    name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END);
                    if(i==activeIndex) ui.eyebrow(tile,"АКТИВНЫЙ"); else note(tile,"В составе");
                    Button edit=button(tile,"Редактировать",()->personDialog("Карточка в этой новелле","Сохранить",p,changed->{
                        int keep=picked.getAsInt();
                        cast.set(index,changed); refresh(keep);
                    }));
                    edit.setContentDescription("Редактировать карточку: "+p.name());
                    Button remove=button(tile,"Убрать",()->confirmCard("Убрать персонажа из новеллы?",
                            "Карточка вне этой новеллы не изменится.","Убрать",()->{
                                int keep=picked.getAsInt();
                                cast.remove(index); refresh(keep==index?-1:keep>index?keep-1:keep);
                            }));
                    remove.setContentDescription("Убрать персонажа: "+p.name());
                }
                carousel.post(()->carousel.scrollTo(offset,0));
            }
            void add(Story.Person p) {
                if(cast.contains(p)) { toast("Эта карточка уже в составе."); return; }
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
        button(characters, "Из библиотеки", () -> {
            if (library.isEmpty()) { toast("В библиотеке ещё нет персонажей."); return; }
            chooseCard("Добавить из библиотеки",library.stream().map(Story.Person::name).toArray(String[]::new),
                    2,library,i->editor.add(library.get(i)));
        });
        button(characters, "Добавить карточку / вставить текст", () -> personDialog(p -> {
            editor.add(p);
            LinearLayout choice=column(); choice.setPadding(dp(20),dp(14),dp(20),dp(15));
            ui.title(choice,"Сохранить и в библиотеке?",21);
            AlertDialog d=dialogBuilder().setView(choice).create();
            actionRow(choice,new Action("Сохранить в библиотеке",()->{
                d.dismiss();
                if(!library.contains(p)) {
                    library.add(p);
                    if(!store()) { library.remove(p); toast("Библиотека не сохранилась."); }
                }
            },true),new Action("Только в новеллу",d::dismiss,false));
            showCardDialog(d);
        }));
        LinearLayout worldPanel=ui.card(body,false);
        ui.eyebrow(worldPanel,"03 / СЕТТИНГ");
        EditText era=field(worldPanel,"Эпоха","",false,example(1,sample)),
                world=field(worldPanel,"Описание мира","",true,example(2,sample));
        LinearLayout openingPanel=ui.card(body,true);
        ui.eyebrow(openingPanel,"04 / ОТПРАВНАЯ ТОЧКА");
        note(openingPanel,"Этот текст станет началом новеллы.");
        LinearLayout startRow=row(openingPanel); startRow.setGravity(Gravity.BOTTOM);
        LinearLayout startField=column(); startRow.addView(startField,new LinearLayout.LayoutParams(0,-2,1));
        EditText opening=field(startField,"Первый абзац или сцена","",true,example(3,sample));
        ui.icon(startRow,ReplayUi.Glyph.WAND,"Сгенерировать отправную точку",()->{
            Models.Settings config=active(); if(config==null) return;
            String name=val(title), period=val(era), setting=val(world);
            List<Story.Person> charactersSnapshot=List.copyOf(cast);
            int i=picked.getAsInt();
            Story.Person playerSnapshot=i>=0 && i<charactersSnapshot.size()?charactersSnapshot.get(i):null;
            Runnable generate=()->run("Придумываю отправную точку…",
                    ()->models.generateOpening(config,name,period,setting,charactersSnapshot,playerSnapshot),
                    text->{opening.setText(text); opening.setSelection(opening.length());});
            if(val(opening).isBlank()) generate.run();
            else confirmCard("Заменить отправную точку?","Новый текст появится в этом поле. Его можно отредактировать.",
                    "Сгенерировать",generate);
        });
        LinearLayout worldActions=row(worldPanel);
        java.util.function.Consumer<Models.World> updateWorld=out->{era.setText(out.era()); world.setText(out.notes());};
        ui.equalButton(worldActions,"Сгенерировать сеттинг",()->{
            Models.Settings c=active(); if(c==null) return;
            Runnable generate=()->run("Придумываю новый мир…",
                    ()->models.randomWorld(c,UUID.randomUUID().toString()),updateWorld);
            if(!val(era).isBlank() || !val(world).isBlank()) confirmCard("Заменить сеттинг?",
                    "Приложение придумает новый мир без опоры на текущие подсказки.","Сгенерировать",generate);
            else generate.run();
        },false);
        ui.equalButton(worldActions,"Расширить сеттинг",()->{
            String e=val(era), w=val(world);
            if(e.isBlank() && w.isBlank()) { world.setError("Добавь эпоху или ключевые слова"); return; }
            Models.Settings c=active(); if(c==null) return;
            run("Развиваю описание мира…",()->models.expandWorld(c,e,w),updateWorld);
        },false);
        ui.button(openingPanel, "Создать историю", () -> {
            if (val(title).isBlank()) { title.setError("Укажи название"); return; }
            if (val(opening).isBlank()) { opening.setError("Нужно начало новеллы"); return; }
            int pick = player.getSelectedItemPosition() - 1;
            if (pick < 0 || pick >= cast.size()) { toast("Выбери активного персонажа."); return; }
            Story s = new Story(UUID.randomUUID().toString(),val(title),val(era),val(world),"",cast,pick);
            String post = opening.getText().toString(); Models.Settings c = active(); if(c == null) return;
            run("Подбираю первые варианты…", () -> models.opening(c,s,post), t -> {
                s.turns.add(t); stories.add(0,s);
                if (!store()) { stories.remove(s); toast("История не сохранилась."); return; }
                chat(s);
            });
        },true);
    }
    private static String defaultModel(String p) {
        return switch(p) {
            case Models.GROQ -> "openai/gpt-oss-120b";
            case Models.ROUTER -> "openrouter/free";
            case Models.GEMINI -> Models.GEMINI_MODEL;
            default -> "";
        };
    }
    private Models.Settings active() {
        String p = prefs.getString("provider", Models.DEMO);
        try { return new Models.Settings(p,prefs.getString("model." + p,defaultModel(p)), Models.DEMO.equals(p) ? "" : vault.read(p)); }
        catch (Exception e) { toast("Ключ не читается. Введи его заново в настройках."); return null; }
    }
    private void settings() {
        page("settings","Настройки");
        LinearLayout provider=ui.card(body,false);
        ui.eyebrow(provider,"МОДЕЛИ");
        note(provider,"В Демо всё происходит на устройстве. Если выберешь реального провайдера, он получит нужные для продолжения данные истории.");
        String p=prefs.getString("provider",Models.DEMO);
        Spinner choice=new Spinner(this); ui.spinner(choice); provider.addView(choice);
        choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,PROVIDERS));
        choice.setSelection(Math.max(0, Arrays.asList(PROVIDERS).indexOf(p)));
        EditText model = field(provider, "ID модели", "", false), key = field(provider,"Новый API-ключ", "",false);
        model.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        TextView info = note(provider,"");
        Button geminiHelp = button(provider,"Открыть Google AI Studio",() -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://aistudio.google.com/apikey"))); }
            catch(ActivityNotFoundException e) { toast("Не удалось открыть браузер."); }
        });
        geminiHelp.setVisibility(View.GONE);
        choice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> a) {}
            @Override public void onItemSelected(android.widget.AdapterView<?> a,View v,int pos,long id) {
                String s=PROVIDERS[pos]; boolean on=pos!=0;
                model.setEnabled(on); key.setEnabled(on); key.setText("");
                model.setText(prefs.getString("model."+s, defaultModel(s)));
                geminiHelp.setVisibility(Models.GEMINI.equals(s)?View.VISIBLE:View.GONE);
                info.setText(!on ? "Демо не требует ключа." :
                        prefs.contains("api."+s) ? "Для этого провайдера сохранён ключ." : "Ключ ещё не сохранён.");
            }
        });
        ui.button(provider,"Сохранить", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (!Models.DEMO.equals(s) && val(model).isBlank()) { model.setError("Укажи ID модели"); return; }
            try {
                if (!Models.DEMO.equals(s)) vault.save(s,val(key));
                if (!prefs.edit().putString("provider",s).putString("model."+s,val(model)).commit())
                    throw new IOException("Настройки не сохранились.");
                toast("Провайдер сохранён."); home();
            } catch (Exception e) { toast("Не удалось сохранить настройки."); }
        },true);
        button(provider,"Удалить сохранённый ключ", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (Models.DEMO.equals(s)) return;
            try { vault.remove(s); info.setText("Ключ не сохранён."); key.setText(""); }
            catch (Exception e) { toast("Не удалось удалить ключ."); }
        });
        button(provider,"Проверить подключение", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (Models.DEMO.equals(s)) { toast("Демо работает локально."); return; }
            try {
                String k = val(key).isBlank() ? vault.read(s) : val(key);
                Models.Settings c = new Models.Settings(s,val(model),k);
                run("Проверяю API…", () -> { models.check(c); return true; }, x -> toast("Модель ответила."));
            } catch (Exception e) { toast("Не удалось прочитать ключ. Введи его заново."); }
        });
        appearanceSettings();
        LinearLayout backups=ui.card(body,true);
        ui.eyebrow(backups,"ДАННЫЕ");
        note(backups,"Переноси новеллы и карточки вручную. Ключи в копию не входят.");
        button(backups,"Резервная копия",this::backupMenu);
        nav("Настройки");
    }
    private Appearance savedAppearance() {
        return new Appearance(Appearance.migrateSize(prefs.getInt("ui.textSize",Appearance.DEFAULT_SIZE)),
                prefs.getInt("ui.accentHue",Appearance.DEFAULT_HUE),
                prefs.getInt("ui.accentBrightness",Appearance.DEFAULT_BRIGHTNESS));
    }
    private void appearanceSettings() {
        Appearance current=savedAppearance();
        LinearLayout look=ui.card(body,false);
        ui.eyebrow(look,"ОФОРМЛЕНИЕ");
        TextView sizeLabel=note(look,"Размер текста");
        SeekBar size=new SeekBar(this); size.setId(View.generateViewId());
        sizeLabel.setLabelFor(size.getId());
        size.setMin(Appearance.MIN_SIZE); size.setMax(Appearance.MAX_SIZE); size.setProgress(current.size()); look.addView(size);
        TextView hueLabel=note(look,"Оттенок акцента");
        SeekBar hue=new SeekBar(this); hue.setId(View.generateViewId()); hueLabel.setLabelFor(hue.getId());
        hue.setMax(359); hue.setProgress(current.hue()); look.addView(hue);
        TextView brightnessLabel=note(look,"Яркость акцента");
        SeekBar brightness=new SeekBar(this); brightness.setId(View.generateViewId()); brightnessLabel.setLabelFor(brightness.getId());
        brightness.setMax(100); brightness.setMin(10); brightness.setProgress(current.brightness()); look.addView(brightness);
        TextView swatch=ui.text(look,"Акцент",15,ReplayUi.INK);
        swatch.setGravity(Gravity.CENTER); swatch.setMinHeight(dp(44));
        TextView prose=ui.text(look,"На лестнице тихо отсчитывали шаги.",19,ReplayUi.TEXT);
        ui.reader(prose);
        java.util.function.Supplier<Appearance> selection=()->new Appearance(
                size.getProgress(),
                hue.getProgress(),brightness.getProgress());
        Runnable preview=()-> {
            Appearance next=selection.get();
            sizeLabel.setText("Размер текста: "+next.size()+"%");
            size.setContentDescription("Размер текста, "+next.size()+" процентов");
            hueLabel.setText("Оттенок акцента: "+next.hue()+"°");
            brightnessLabel.setText("Яркость акцента: "+next.brightness()+"%");
            hue.setContentDescription("Оттенок акцента, "+next.hue()+" градусов");
            brightness.setContentDescription("Яркость акцента, "+next.brightness()+" процентов");
            prose.setTextSize(19*next.scale());
            swatch.setTextSize(15*next.scale());
            swatch.setTextColor(next.onAccent());
            android.graphics.drawable.GradientDrawable tile=new android.graphics.drawable.GradientDrawable();
            tile.setColor(next.accent()); tile.setCornerRadius(dp(13));
            swatch.setBackground(tile);
            android.content.res.ColorStateList tint=android.content.res.ColorStateList.valueOf(next.accentOnDark());
            size.setProgressTintList(tint); size.setThumbTintList(tint);
            hue.setProgressTintList(tint); hue.setThumbTintList(tint);
            brightness.setProgressTintList(tint); brightness.setThumbTintList(tint);
        };
        SeekBar.OnSeekBarChangeListener change=new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s,int progress,boolean user) { preview.run(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        hue.setOnSeekBarChangeListener(change); brightness.setOnSeekBarChangeListener(change);
        size.setOnSeekBarChangeListener(change);
        preview.run();
        ui.button(look,"Применить оформление",()-> {
            Appearance next=selection.get();
            if(!prefs.edit().putInt("ui.textSize",next.size()).putInt("ui.accentHue",next.hue())
                    .putInt("ui.accentBrightness",next.brightness()).commit()) {
                toast("Оформление не сохранилось."); return;
            }
            ui.appearance(next);
            ui.applyTo(root);
            toast("Оформление сохранено.");
        },true);
        button(look,"Исходный акцент и размер",()-> {
            size.setProgress(Appearance.DEFAULT_SIZE);
            hue.setProgress(Appearance.DEFAULT_HUE); brightness.setProgress(Appearance.DEFAULT_BRIGHTNESS);
            preview.run();
        });
    }
    private void chat(Story s) { chat(s,false); }
    private void chat(Story s,boolean animateNew) {
        page("chat",s.title); current=s;
        prefs.edit().putString("ui.resume",s.id).apply();
        LinearLayout info=ui.card(body,false);
        ui.eyebrow(info,"АРХИВ НОВЕЛЛЫ");
        LinearLayout role=row(info); role.setGravity(Gravity.CENTER_VERTICAL);
        Story.Person activePerson=s.people.get(s.player);
        ui.avatar(role,activePerson,38);
        LinearLayout status=column(); role.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        label(status,"Активный персонаж: "+activePerson.name());
        note(status,prefs.getString("provider",Models.DEMO));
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
            chip.setContentDescription("Карточка персонажа: "+p.name());
            chip.setTooltipText(p.name());
            chip.setFocusable(true);
            chip.setOnClickListener(v->{ if(!busy) editStoryPerson(s,index); });
        }
        storySettings=button(info,"Настройки новеллы",()->storyMenu(s));
        ui.eyebrow(body,"ТЕКСТ НОВЕЛЛЫ");
        List<String> scenes=s.scenes();
        View lastScene=null;
        for(String scene:scenes) {
            LinearLayout bubble=ui.bubble(body,true);
            ui.reader(ui.text(bubble,scene,19,ReplayUi.TEXT));
            lastScene=bubble;
        }
        typing=ui.bubble(body,false); ui.typing(typing);
        typing.setVisibility(View.GONE);
        nextActions=column(); body.addView(nextActions);
        if(!s.turns.isEmpty()) {
            ui.eyebrow(nextActions,"СЛЕДУЮЩИЙ ХОД");
            List<String> options=s.turns.get(s.turns.size()-1).options();
            int number=0;
            for(String option:options) {
                LinearLayout optionRow=ui.bubble(nextActions,false);
                TextView text=ui.text(optionRow,option,15,ReplayUi.TEXT);
                text.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                text.setPadding(0,dp(3),dp(2),dp(4));
                int i=++number;
                ui.icon(optionRow,ReplayUi.Glyph.INSERT,"Вставить вариант "+i+" для правки",()->{
                    if(busy) return;
                    int a=composer.getSelectionStart(), b=composer.getSelectionEnd();
                    if(a<0 || b<0) a=b=composer.length();
                    composer.getText().replace(Math.min(a,b),Math.max(a,b),option);
                    composer.requestFocus();
                    if(composer.getWindowInsetsController()!=null)
                        composer.getWindowInsetsController().show(WindowInsets.Type.ime());
                });
                ui.icon(optionRow,ReplayUi.Glyph.SEND,"Отправить вариант "+i,()->send(s,option));
            }
        }
        LinearLayout fixed=row(root);
        fixed.setGravity(Gravity.BOTTOM); fixed.setPadding(0,dp(8),0,dp(9));
        ui.avatar(fixed,activePerson,34);
        FrameLayout avatar=(FrameLayout)fixed.getChildAt(0);
        LinearLayout.LayoutParams avatarParams=(LinearLayout.LayoutParams)avatar.getLayoutParams();
        avatarParams.gravity=Gravity.CENTER_VERTICAL; avatar.setLayoutParams(avatarParams);
        composer=new EditText(this);
        composer.setHint("Твой следующий ход"); composer.setText(s.draft); composer.setMaxLines(5);
        composer.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ui.edit(composer);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1); cp.rightMargin=dp(8);
        fixed.addView(composer,cp);
        composer.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence x,int a,int c,int f) {}
            public void onTextChanged(CharSequence x,int a,int before,int count) {
                s.draft=x.toString(); if(!store()) composer.setError("Не удалось сохранить черновик");
            }
            public void afterTextChanged(Editable e) {}
        });
        sendButton=ui.icon(fixed,ReplayUi.Glyph.SEND,"Отправить ход",()->send(s,val(composer)));
        View anchor=lastScene;
        if(scenes.size()>1 && anchor!=null) scroll.post(()-> {
            if(current!=s) return;
            scroll.scrollTo(0,anchor.getTop()-dp(12));
            if(animateNew && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                anchor.setAlpha(.30f); anchor.setTranslationY(dp(5));
                anchor.animate().alpha(1).translationY(0).setDuration(270)
                        .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator()).start();
            }
        });
    }
    private void chatPending(Story s,boolean waiting) {
        if(current!=s) return;
        WindowInsetsController controls=composer.getWindowInsetsController();
        if(waiting && controls!=null) controls.hide(WindowInsets.Type.ime());
        nextActions.setVisibility(waiting?View.GONE:View.VISIBLE);
        typing.setVisibility(waiting?View.VISIBLE:View.GONE);
        composer.setEnabled(!waiting); sendButton.setEnabled(!waiting);
        sendButton.setAlpha(waiting?.5f:1f); storySettings.setEnabled(!waiting);
        ScrollView panel=scroll; View target=waiting?typing:nextActions;
        panel.post(()->{
            if(current==s && scroll==panel && target.isShown())
                panel.smoothScrollTo(0,waiting?target.getBottom():Math.max(0,target.getTop()-dp(40)));
        });
    }
    private void send(Story s,String answer) {
        if (busy || answer.isBlank()) return;
        Models.Settings c=active(); if(c==null) return;
        String oldDraft=s.draft, text=answer.strip();
        if (!store()) { toast("Черновик не сохранился. Ход не отправлен."); return; }
        chatPending(s,true);
        launch(()->models.next(c,s,text), turn->{
            String retained=oldDraft.strip().equals(text)?"":oldDraft;
            s.turns.add(turn); s.draft=retained;
            if (!store()) {
                s.turns.remove(s.turns.size()-1); s.draft=oldDraft;
                chatPending(s,false); toast("Ход не сохранился. Ответ можно повторить."); return;
            }
            chat(s,true);
        },()->chatPending(s,false));
    }
    private void storyMenu(Story s) {
        String[] options={"Редактировать персонажей","Создать ветку","Скачать .txt","Скачать .md"};
        chooseCard("Настройки новеллы",options,i->{
            switch(i) {
                case 0 -> editStoryPeople(s);
                case 1 -> branchMenu(s);
                case 2 -> exportStory(s,false);
                case 3 -> exportStory(s,true);
            }
        });
    }
    private void editStoryPeople(Story s) {
        String[] names=s.people.stream().map(Story.Person::name).toArray(String[]::new);
        chooseCard("Персонажи этой новеллы",names,2,s.people,i->editStoryPerson(s,i));
    }
    private void editStoryPerson(Story s,int index) {
        Story.Person old=s.people.get(index);
        personDialog("Карточка в этой новелле","Сохранить",old,changed->{
            s.replacePerson(index,changed);
            if(!store()) { s.replacePerson(index,old); toast("Карточка не сохранилась."); }
            else toast("Изменения применятся к следующим ходам.");
            chat(s);
        });
    }
    private void branchMenu(Story s) {
        if (s.turns.isEmpty()) { toast("В этой новелле пока нет текста."); return; }
        String[] points = new String[s.turns.size()];
        points[0] = "После вступления";
        for (int i=1;i<points.length;i++) points[i]="После хода " + i;
        chooseCard("С какого места продолжить по-другому?",points,3,List.of(),i->{
            LinearLayout form=column(); form.setPadding(dp(20),dp(14),dp(20),dp(15));
            ui.title(form,"Новая ветка",21);
            note(form,"Это отдельная новелла. Исходная история не изменится.");
            EditText name=field(form,"Название ветки",s.title+" · ветка",false);
            AlertDialog confirmation=dialogBuilder().setView(form).create();
            actionRow(form,new Action("Создать",()->{
                if(val(name).isBlank()) { name.setError("Укажи название"); return; }
                Story copy=s.branch(UUID.randomUUID().toString(),val(name),i+1);
                stories.add(0,copy);
                if(!store()) { stories.remove(copy); toast("Ветка не сохранилась."); return; }
                confirmation.dismiss(); chat(copy);
            },true),new Action("Отмена",confirmation::dismiss,false));
            showCardDialog(confirmation);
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
        } catch (IOException e) { staged.delete(); pendingExport=null; toast("Не удалось подготовить файл."); return; }
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime);
        i.putExtra(Intent.EXTRA_TITLE,filename);
        try { startActivityForResult(i,EXPORT); }
        catch (android.content.ActivityNotFoundException e) { staged.delete(); pendingExport=null; toast("Нет приложения для сохранения файла."); }
    }
    private void backupMenu() {
        dialogBuilder().setTitle("Резервная копия")
                .setMessage("В файл входят новеллы, ходы и карточки. API-ключи и настройки моделей не сохраняются. "
                        + "Это ручной перенос: Replay сам не отправляет файл в облако.")
                .setPositiveButton("Сохранить копию",(d,i)-> {
                    String json = Backlog.backup(stories,library).toString();
                    if(json.getBytes(StandardCharsets.UTF_8).length>BACKUP_LIMIT) {
                        toast("Копия превышает 12 МБ."); return;
                    }
                    chooseDestination("Replay-backup.json","application/json",json);
                })
                .setNeutralButton("Импортировать",(d,i)-> {
                    Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    open.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"});
                    try { startActivityForResult(open,IMPORT); }
                    catch (android.content.ActivityNotFoundException e) { toast("Нет приложения для выбора файла."); }
                }).setNegativeButton("Закрыть",null).show();
    }
    private Backlog.Backup readBackup(android.net.Uri uri) throws Exception {
        try (InputStream in=getContentResolver().openInputStream(uri); ByteArrayOutputStream data=new ByteArrayOutputStream()) {
            if (in==null) throw new IOException("Не удалось открыть файл.");
            byte[] buf=new byte[8192]; int n;
            while((n=in.read(buf))!=-1) {
                if(data.size()+n>BACKUP_LIMIT) throw new IOException("Копия превышает 12 МБ.");
                data.write(buf,0,n);
            }
            try { return Backlog.readBackup(new JSONObject(new String(data.toByteArray(),StandardCharsets.UTF_8))); }
            catch (JSONException | IllegalArgumentException e) { throw new IOException("Не удалось прочитать копию Replay."); }
        }
    }
    private void confirmImport(Backlog.Backup backup) {
        Set<String> seen = new HashSet<>();
        stories.forEach(s->seen.add(s.id));
        List<Story> addStories=backup.stories().stream().filter(s->seen.add(s.id)).collect(java.util.stream.Collectors.toList());
        Set<Story.Person> existing=new HashSet<>(library);
        List<Story.Person> addPeople=backup.library().stream().filter(existing::add).collect(java.util.stream.Collectors.toList());
        if(addStories.isEmpty() && addPeople.isEmpty()) { toast("Новых записей в копии нет."); return; }
        dialogBuilder().setTitle("Импортировать копию?")
                .setMessage("Добавятся новеллы: "+addStories.size()+", карточки: "+addPeople.size()
                        +". Уже существующие записи не заменяются.")
                .setNegativeButton("Отмена",null).setPositiveButton("Добавить",(dialog,i)-> {
                    int oldStories=stories.size(), oldPeople=library.size();
                    stories.addAll(addStories); library.addAll(addPeople);
                    if(!store()) {
                        stories.subList(oldStories,stories.size()).clear(); library.subList(oldPeople,library.size()).clear();
                        toast("Записи не удалось сохранить.");
                    } else { home(); toast("Копия импортирована."); }
                }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PHOTO) {
            Consumer<android.net.Uri> callback=pendingPhoto; pendingPhoto=null;
            if(callback!=null && result==RESULT_OK && data!=null && data.getData()!=null) callback.accept(data.getData());
            return;
        }
        if(request==IMPORT && result==RESULT_OK && data!=null && data.getData()!=null) {
            android.net.Uri uri=data.getData();
            run("Читаю копию…",()->readBackup(uri),this::confirmImport);
            return;
        }
        if (request!=EXPORT) return;
        File staged=pendingExport; pendingExport=null;
        if(staged==null) return;
        try {
            if (result!=RESULT_OK || data==null || data.getData()==null) return;
            try (InputStream in = new FileInputStream(staged);
                 OutputStream out=getContentResolver().openOutputStream(data.getData())) {
                if(out==null) throw new IOException();
                in.transferTo(out); toast("Файл сохранён.");
            }
        } catch(Exception e) { toast("Не удалось записать файл."); }
        finally { staged.delete(); }
    }
    private ProgressDialog progress;
    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        if(busy) return;
        ProgressDialog dialog=new ProgressDialog(this,R.style.ReplayDialog);
        dialog.setMessage(message); dialog.setCancelable(false); dialog.show(); progress=dialog;
        launch(work,result->{dialog.dismiss(); progress=null; done.accept(result);},
                ()->{dialog.dismiss(); progress=null;});
    }
    private <T> void launch(Callable<T> work, Consumer<T> done, Runnable failed) {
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
                failed.run();
                if(finalError instanceof SocketTimeoutException) toast("Модель не ответила вовремя. Можно повторить.");
                else if(finalError instanceof java.net.UnknownHostException || finalError instanceof java.net.ConnectException)
                    toast("Не удалось подключиться. Проверь интернет.");
                else if(finalError instanceof android.graphics.ImageDecoder.DecodeException)
                    toast("Не удалось открыть фото. Попробуй другое изображение.");
                else if(finalError instanceof JSONException || finalError instanceof IllegalArgumentException)
                    toast("Ответ модели не подошёл по формату. Можно повторить.");
                else if(finalError.getClass()==IOException.class && finalError.getMessage()!=null) toast(finalError.getMessage());
                else toast("Не удалось выполнить запрос. Можно повторить.");
            });
        });
    }
}
