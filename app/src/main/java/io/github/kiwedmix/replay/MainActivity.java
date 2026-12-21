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
    private static final int EXPORT = 3, IMPORT = 4;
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
    @Override protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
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
        if (!id.equals("home")) button(bar, "Назад", this::onBackPressed);
        TextView heading = new TextView(this);
        heading.setText(id.equals("home") ? "REPLAY" : title); ui.resizeText(heading,id.equals("home")?27:21);
        heading.setTextColor(ReplayUi.TEXT); heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        if (id.equals("home")) ui.wordmark(heading);
        heading.setSingleLine(true); heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setPadding(dp(id.equals("home")?0:8),dp(7),dp(8),dp(8));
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
        TextView caption=note(at,name);
        EditText v=new EditText(this);
        v.setId(View.generateViewId()); caption.setLabelFor(v.getId());
        v.setHint(name); v.setText(initial);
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
        ui.eyebrow(hero,"ЛИЧНАЯ БИБЛИОТЕКА");
        ui.title(hero,"Мои новеллы",33);
        note(hero,stories.isEmpty()?"Начни историю. Мир ответит на твой ход.":"Открой историю с того места, где остановилась.");
        ui.button(hero,"Новая новелла",this::setup,true);
        String resume=prefs.getString("ui.resume","");
        Story recent=stories.stream().filter(s->s.id.equals(resume)).findFirst().orElse(stories.isEmpty()?null:stories.get(0));
        if(recent!=null) {
            ui.eyebrow(body,"ПРОДОЛЖИТЬ");
            storyCard(recent,true);
            if(stories.size()>1) ui.eyebrow(body,"ДРУГИЕ НОВЕЛЛЫ");
            for(Story s:stories) if(s!=recent) storyCard(s,false);
        } else {
            LinearLayout empty=ui.card(body,true);
            ui.title(empty,"Здесь пока тихо",18);
            note(empty,"Сохранённые новеллы появятся здесь.");
        }
        nav("Новеллы");
    }
    private void storyCard(Story s,boolean recent) {
        LinearLayout card=ui.card(body,false);
        ui.title(card,s.title,22);
        String role=s.people.get(s.player).name();
        int turns=Math.max(0,s.turns.size()-1);
        note(card,(s.era.isBlank()?role:s.era+"  ·  "+role)+"  ·  Ходов: "+turns);
        if(!s.turns.isEmpty()) {
            List<String> scenes=s.scenes();
            String preview=scenes.get(scenes.size()-1).replace((char)10,' ').strip();
            TextView excerpt=note(card,preview);
            excerpt.setMaxLines(2); excerpt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        button(card,recent?"Продолжить":"Открыть",()->chat(s));
    }
    private void people() {
        page("people", "Персонажи");
        ui.eyebrow(body,"ОБЩАЯ БИБЛИОТЕКА");
        note(body,"Карточки можно использовать в разных новеллах.");
        ui.button(body, "Новый персонаж", () -> personDialog(p -> {
            library.add(p);
            if (!store()) { library.remove(p); toast("Не удалось сохранить персонажа."); }
            people();
        }),true);
        if (library.isEmpty()) note(body,"Пока нет персонажей.");
        for (int i=0; i<library.size(); i++) {
            int index = i;
            Story.Person p = library.get(i);
            LinearLayout card=ui.card(body,false);
            ui.title(card,p.name(),21);
            String details=String.join(" · ",java.util.stream.Stream.of(p.age(),p.job()).filter(x->!x.isBlank()).toArray(String[]::new));
            if(!details.isBlank()) note(card,details);
            if(!p.notes().isBlank()) label(card,p.notes());
            button(card,"Удалить «" + p.name() + "»",()->deleteFromLibrary(index,p));
        }
        nav("Персонажи");
    }
    private void deleteFromLibrary(int index, Story.Person p) {
        new AlertDialog.Builder(this).setTitle("Удалить «" + p.name() + "»?")
                .setMessage("Карточка исчезнет из библиотеки. В уже созданных новеллах персонаж останется.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (d,i) -> {
                    library.remove(index);
                    if (!store()) { library.add(index,p); toast("Не удалось удалить карточку."); }
                    people();
                }).show();
    }
    private void personDialog(Consumer<Story.Person> accept) {
        personDialog("Карточка персонажа", "Добавить", new Story.Person("","","",""), accept);
    }
    private void personDialog(String title,String submit,Story.Person initial,Consumer<Story.Person> accept) {
        LinearLayout form = column(); form.setPadding(dp(16),0,dp(16),0);
        EditText name = field(form, "Имя", initial.name(), false), age = field(form,"Возраст", initial.age(),false),
                job = field(form,"Профессия", initial.job(),false), notes = field(form,"Описание (можно вставить текст)", initial.notes(),true);
        button(form,"Разобрать вставленный текст", () -> {
            Story.Person parsed = Backlog.parseCard(new Story.Person(val(name),val(age),val(job),notes.getText().toString()));
            if (val(name).equals(parsed.name()) && val(age).equals(parsed.age()) && val(job).equals(parsed.job())) {
                toast("Пустых полей не заполнено. Ищу строки «Имя:», «Возраст:» и «Профессия:».");
                return;
            }
            name.setText(parsed.name()); age.setText(parsed.age()); job.setText(parsed.job());
            toast("Проверь заполненные поля. Исходный текст сохранён.");
        });
        ScrollView wrap = new ScrollView(this); wrap.addView(form);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(wrap)
                .setNegativeButton("Отмена", null).setPositiveButton(submit, null).create();
        d.setOnShowListener(v -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x -> {
            if (val(name).isBlank()) { name.setError("Нужно имя"); return; }
            d.dismiss(); accept.accept(new Story.Person(val(name), val(age), val(job), val(notes)));
        }));
        d.show();
    }
    private void setup() {
        page("setup", "Новая новелла");
        ArrayList<Story.Person> cast = new ArrayList<>();
        LinearLayout identity = ui.card(body,false);
        ui.eyebrow(identity,"01 / НАЗВАНИЕ");
        EditText title=field(identity,"Название новеллы","",false);
        LinearLayout characters=ui.card(body,false);
        ui.eyebrow(characters,"02 / ПЕРСОНАЖИ");
        note(characters,"Собери состав и выбери, за кого играешь.");
        Spinner player=new Spinner(this); ui.spinner(player); characters.addView(player);
        java.util.function.Supplier<Story.Person> selected = () -> {
            int i = player.getSelectedItemPosition() - 1;
            return i >= 0 && i < cast.size() ? cast.get(i) : null;
        };
        Consumer<Story.Person> refresh = keep -> {
            ArrayList<String> a = new ArrayList<>(); a.add("Выбрать своего персонажа");
            cast.forEach(p -> a.add(p.name()));
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, a);
            player.setAdapter(adapter);
            player.setSelection(keep == null ? 0 : cast.indexOf(keep) + 1);
        };
        refresh.accept(null);
        Consumer<Story.Person> add = p -> {
            if (cast.contains(p)) return;
            Story.Person keep = selected.get();
            cast.add(p);
            refresh.accept(cast.size() == 1 ? p : keep);
        };
        button(characters, "Из библиотеки", () -> {
            if (library.isEmpty()) { toast("В библиотеке ещё нет персонажей."); return; }
            String[] names = library.stream().map(Story.Person::name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Добавить в историю").setItems(names, (d,i) -> {
                add.accept(library.get(i));
            }).show();
        });
        button(characters, "Добавить карточку / вставить текст", () -> personDialog(p -> {
            new AlertDialog.Builder(this).setMessage("Сохранить карточку и в общей библиотеке?")
                    .setPositiveButton("Да", (d,i) -> {
                        if (!library.contains(p)) {
                            library.add(p); if (!store()) { library.remove(p); toast("Библиотека не сохранилась."); }
                        }
                        add.accept(p);
                    })
                    .setNegativeButton("Только в новеллу", (d,i) -> { add.accept(p); }).show();
        }));
        button(characters, "Убрать из этой новеллы", () -> {
            if (cast.isEmpty()) { toast("В новеллу пока никто не добавлен."); return; }
            String[] names = cast.stream().map(Story.Person::name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Убрать персонажа из новеллы")
                    .setItems(names, (d,i) -> {
                        Story.Person keep = selected.get();
                        cast.remove(i);
                        refresh.accept(keep);
                    }).setNegativeButton("Отмена", null).show();
        });
        LinearLayout worldPanel=ui.card(body,false);
        ui.eyebrow(worldPanel,"03 / СЕТТИНГ");
        EditText era = field(worldPanel, "Эпоха", "", false), world = field(worldPanel, "Описание мира", "", true);
        LinearLayout openingPanel=ui.card(body,true);
        ui.eyebrow(openingPanel,"04 / ОТПРАВНАЯ ТОЧКА");
        note(openingPanel,"Этот текст станет началом новеллы.");
        EditText opening = field(openingPanel, "Первый абзац или сцена", "", true);
        button(worldPanel, "Сгенерировать сеттинг", () -> {
            String e=val(era), w=val(world), p=val(opening); Models.Settings c = active();
            if(c == null) return;
            run("Генерация сеттинга…", () -> models.world(c,e,w,p), out -> { era.setText(out.era()); world.setText(out.notes()); });
        });
        ui.button(openingPanel, "Создать историю", () -> {
            if (val(title).isBlank()) { title.setError("Укажи название"); return; }
            if (val(opening).isBlank()) { opening.setError("Нужно начало новеллы"); return; }
            int pick = player.getSelectedItemPosition() - 1;
            if (pick < 0 || pick >= cast.size()) { toast("Выбери своего персонажа."); return; }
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
        return new Appearance(prefs.getInt("ui.textSize",Appearance.DEFAULT_SIZE),
                prefs.getInt("ui.accentHue",Appearance.DEFAULT_HUE),
                prefs.getInt("ui.accentBrightness",Appearance.DEFAULT_BRIGHTNESS));
    }
    private void appearanceSettings() {
        Appearance current=savedAppearance();
        LinearLayout look=ui.card(body,false);
        ui.eyebrow(look,"ОФОРМЛЕНИЕ");
        TextView sizeLabel=note(look,"Размер текста");
        Spinner size=new Spinner(this); size.setId(View.generateViewId());
        sizeLabel.setLabelFor(size.getId());
        ui.spinner(size); look.addView(size);
        size.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Компактный","Обычный","Крупный"}));
        size.setSelection(current.size());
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
                size.getSelectedItemPosition()<0?current.size():size.getSelectedItemPosition(),
                hue.getProgress(),brightness.getProgress());
        Runnable preview=()-> {
            Appearance next=selection.get();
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
            hue.setProgressTintList(tint); hue.setThumbTintList(tint);
            brightness.setProgressTintList(tint); brightness.setThumbTintList(tint);
        };
        SeekBar.OnSeekBarChangeListener change=new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s,int progress,boolean user) { preview.run(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        hue.setOnSeekBarChangeListener(change); brightness.setOnSeekBarChangeListener(change);
        size.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p,View v,int pos,long id) { preview.run(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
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
            size.setSelection(Appearance.DEFAULT_SIZE);
            hue.setProgress(Appearance.DEFAULT_HUE); brightness.setProgress(Appearance.DEFAULT_BRIGHTNESS);
            preview.run();
        });
    }
    private void chat(Story s) {
        page("chat",s.title); current=s;
        prefs.edit().putString("ui.resume",s.id).apply();
        LinearLayout info=ui.card(body,false);
        ui.eyebrow(info,"АРХИВ НОВЕЛЛЫ");
        note(info,"Ты играешь за "+s.people.get(s.player).name()+"  ·  "+prefs.getString("provider",Models.DEMO));
        button(info,"Настройки новеллы",()->storyMenu(s));
        LinearLayout manuscript=ui.card(body,true);
        ui.eyebrow(manuscript,"ТЕКСТ НОВЕЛЛЫ");
        List<String> scenes=s.scenes();
        View lastScene=null;
        for(String scene:scenes) {
            TextView prose=ui.text(manuscript,scene,19,ReplayUi.TEXT);
            ui.reader(prose);
            lastScene=prose;
        }
        if(!s.turns.isEmpty()) {
            ui.eyebrow(body,"СЛЕДУЮЩИЙ ХОД");
            note(body,"Отправь вариант сразу, измени его или напиши свой.");
            List<String> options=s.turns.get(s.turns.size()-1).options();
            int i=0;
            for(String option:options) {
                LinearLayout card=ui.card(body,false);
                ui.eyebrow(card,String.format(Locale.ROOT,"%02d",++i));
                label(card,option);
                LinearLayout actions=row(card);
                Button pick=ui.equalButton(actions,"Отправить",()->send(s,option),false);
                pick.setContentDescription("Отправить вариант "+i);
                Button insert=ui.equalButton(actions,"Вставить для правки",()-> {
                    int a=composer.getSelectionStart(), b=composer.getSelectionEnd();
                    if(a<0 || b<0) a=b=composer.length();
                    composer.getText().replace(Math.min(a,b),Math.max(a,b),option);
                    composer.requestFocus();
                },false);
                insert.setContentDescription("Вставить вариант "+i+" для правки");
            }
        }
        LinearLayout fixed=row(root);
        fixed.setGravity(Gravity.BOTTOM); fixed.setPadding(0,dp(8),0,dp(9));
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
        ui.button(fixed,"Отправить",()->send(s,val(composer)),true);
        View anchor=lastScene;
        if(scenes.size()>1 && anchor!=null) scroll.post(()-> {
            if(current==s) scroll.scrollTo(0,manuscript.getTop()+anchor.getTop()-dp(20));
        });
    }
    private void send(Story s,String answer) {
        if (busy || answer.isBlank()) return;
        Models.Settings c=active(); if(c==null) return;
        String oldDraft=s.draft, text=answer.strip();
        if (!oldDraft.equals(text)) composer.setText(text);
        if (!store()) { toast("Черновик не сохранился. Ход не отправлен."); return; }
        run("Продолжаю историю…", () -> models.next(c,s,text), turn -> {
            String retained = oldDraft.strip().equals(text) ? "" : oldDraft;
            s.turns.add(turn); s.draft=retained;
            if (!store()) {
                s.turns.remove(s.turns.size()-1); s.draft=text; toast("Ход не сохранился. Ответ можно повторить."); return;
            }
            chat(s);
        });
    }
    private void storyMenu(Story s) {
        String[] options = {"Редактировать персонажей","Похожие истории","Создать ветку","Скачать .txt","Скачать .md"};
        new AlertDialog.Builder(this).setTitle("Настройки новеллы").setItems(options,(d,i)-> {
            switch(i) {
                case 0 -> editStoryPeople(s);
                case 1 -> similarStories(s);
                case 2 -> branchMenu(s);
                case 3 -> exportStory(s,false);
                case 4 -> exportStory(s,true);
            }
        }).setNegativeButton("Закрыть",null).show();
    }
    private void editStoryPeople(Story s) {
        String[] names = s.people.stream().map(Story.Person::name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Персонажи этой новеллы").setItems(names,(d,i)-> {
            Story.Person old = s.people.get(i);
            personDialog("Карточка в этой новелле","Сохранить",old,changed-> {
                s.replacePerson(i,changed);
                if (!store()) { s.replacePerson(i,old); toast("Карточка не сохранилась."); }
                else toast("Изменения применятся к следующим ходам.");
                chat(s);
            });
        }).setNegativeButton("Закрыть",null).show();
    }
    private void similarStories(Story s) {
        List<Backlog.Match> matches = Backlog.similar(s,stories);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Похожие истории");
        if (matches.isEmpty()) dialog.setMessage("Нет похожих новелл в твоей библиотеке.");
        else dialog.setItems(matches.stream().map(m->m.story().title + " · " + m.reason()).toArray(String[]::new),
                (d,i)->chat(matches.get(i).story()));
        dialog.setNegativeButton("Закрыть",null).show();
    }
    private void branchMenu(Story s) {
        if (s.turns.isEmpty()) { toast("В этой новелле пока нет текста."); return; }
        String[] points = new String[s.turns.size()];
        points[0] = "После вступления";
        for (int i=1;i<points.length;i++) points[i]="После хода " + i;
        new AlertDialog.Builder(this).setTitle("С какого места продолжить по-другому?")
                .setItems(points,(d,i)-> {
                    EditText name = new EditText(this);
                    name.setSingleLine(true); name.setText(s.title + " · ветка");
                    AlertDialog confirmation = new AlertDialog.Builder(this).setTitle("Название новой ветки")
                            .setMessage("Это отдельная новелла. Исходная история не изменится.")
                            .setView(name).setNegativeButton("Отмена",null).setPositiveButton("Создать",null).create();
                    confirmation.setOnShowListener(v->confirmation.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b-> {
                        if (val(name).isBlank()) { name.setError("Укажи название"); return; }
                        Story copy=s.branch(UUID.randomUUID().toString(),val(name),i+1);
                        stories.add(0,copy);
                        if (!store()) { stories.remove(copy); toast("Ветка не сохранилась."); return; }
                        confirmation.dismiss(); chat(copy);
                    }));
                    confirmation.show();
                }).setNegativeButton("Отмена",null).show();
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
        new AlertDialog.Builder(this).setTitle("Резервная копия")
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
        new AlertDialog.Builder(this).setTitle("Импортировать копию?")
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
    private <T> void run(String message, Callable<T> work, Consumer<T> done) {
        if (busy) return;
        busy=true;
        ProgressDialog dialog=new ProgressDialog(this); dialog.setMessage(message); dialog.setCancelable(false); dialog.show();
        worker.execute(() -> {
            T result=null; Exception error=null;
            try { result=work.call(); } catch(Exception e) { error=e; }
            T finalResult=result; Exception finalError=error;
            runOnUiThread(() -> {
                if(isDestroyed() || isFinishing()) return;
                busy=false; dialog.dismiss();
                if(finalError==null) done.accept(finalResult);
                else if(finalError instanceof SocketTimeoutException) toast("Модель не ответила вовремя. Можно повторить.");
                else if(finalError instanceof java.net.UnknownHostException || finalError instanceof java.net.ConnectException)
                    toast("Не удалось подключиться. Проверь интернет.");
                else if(finalError instanceof JSONException || finalError instanceof IllegalArgumentException)
                    toast("Ответ модели не подошёл по формату. Можно повторить.");
                else if(finalError instanceof IOException && finalError.getMessage()!=null
                        && finalError.getClass()==IOException.class) toast(finalError.getMessage());
                else toast("Не удалось выполнить запрос. Можно повторить.");
            });
        });
    }
}
