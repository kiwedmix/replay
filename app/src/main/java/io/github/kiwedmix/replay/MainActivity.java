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
    private static final int EXPORT = 3;
    private static final String[] PROVIDERS = {Models.DEMO, Models.GROQ, Models.ROUTER};
    private final ArrayList<Story> stories = new ArrayList<>();
    private final ArrayList<Story.Person> library = new ArrayList<>();
    private final Models models = new Models();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Vault vault;
    private LinearLayout root, body;
    private ScrollView scroll;
    private EditText composer;
    private Story current;
    private byte[] pendingExport;
    private boolean busy, damaged;
    private String screen = "home";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("replay", MODE_PRIVATE); vault = new Vault(prefs);
        try {
            JSONArray a = new JSONArray(prefs.getString("stories", "[]"));
            JSONArray b = new JSONArray(prefs.getString("library", "[]"));
            for (int i=0; i<a.length(); i++) stories.add(Story.read(a.getJSONObject(i)));
            for (int i=0; i<b.length(); i++) library.add(Story.Person.read(b.getJSONObject(i)));
        } catch (Exception e) { damaged = true; }
        if (state != null) pendingExport = state.getByteArray("export");
        String id = state == null ? "" : state.getString("story", "");
        Story saved = stories.stream().filter(s -> s.id.equals(id)).findFirst().orElse(null);
        if (saved != null && !damaged) chat(saved); else home();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        if (current != null) out.putString("story", current.id);
        if (pendingExport != null && pendingExport.length < 200000) out.putByteArray("export", pendingExport);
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
        root = column(); root.setPadding(dp(16), dp(12), dp(16), dp(8));
        setContentView(root);
        LinearLayout bar = row(root); bar.setGravity(Gravity.CENTER_VERTICAL);
        if (!id.equals("home")) button(bar, "Назад", this::onBackPressed);
        TextView heading = new TextView(this); heading.setText(title); heading.setTextSize(23);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(dp(8),dp(8),dp(4),dp(8));
        bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        scroll = new ScrollView(this); scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        body = column(); scroll.addView(body);
    }
    private TextView label(LinearLayout at, String text) {
        TextView v = new TextView(this); v.setText(text); v.setTextSize(16); v.setPadding(0, dp(8), 0, dp(8));
        v.setTextIsSelectable(true); at.addView(v, new LinearLayout.LayoutParams(-1,-2)); return v;
    }
    private Button button(LinearLayout at, String text, Runnable click) {
        Button b = new Button(this); b.setText(text); b.setAllCaps(false); b.setOnClickListener(v -> click.run()); at.addView(b); return b;
    }
    private EditText field(LinearLayout at, String name, String initial, boolean multi) {
        EditText v = new EditText(this);
        v.setHint(name); v.setText(initial);
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multi) { v.setMinLines(2); v.setGravity(Gravity.TOP); }
        else v.setSingleLine(true);
        at.addView(v, new LinearLayout.LayoutParams(-1, -2)); return v;
    }
    private String val(EditText v) { return v.getText().toString().strip(); }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    private void home() {
        page("home", "Replay");
        if (damaged) { label(body,"Не удалось прочитать локальные данные. Запись отключена, чтобы не потерять файлы."); return; }
        button(body, "Новая новелла", this::setup);
        button(body, "Настройки моделей", this::settings);
        button(body, "Библиотека персонажей", this::people);
        if (stories.isEmpty()) label(body, "Здесь появятся твои новеллы.");
        for (Story s : stories) button(body, s.title, () -> chat(s));
    }
    private void people() {
        page("people", "Персонажи");
        button(body, "Новый персонаж", () -> personDialog(p -> {
            library.add(p);
            if (!store()) { library.remove(p); toast("Не удалось сохранить персонажа."); }
            people();
        }));
        for (int i=0; i<library.size(); i++) {
            int index = i;
            Story.Person p = library.get(i);
            label(body, p.name() + "  " + p.age() + "  " + p.job() + "\n" + p.notes());
            button(body, "Удалить «" + p.name() + "»", () -> deleteFromLibrary(index, p));
        }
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
        LinearLayout form = column(); form.setPadding(dp(16),0,dp(16),0);
        EditText name = field(form, "Имя", "", false), age = field(form,"Возраст", "",false),
                job = field(form,"Профессия", "",false), notes = field(form,"Описание (можно вставить текст)", "",true);
        ScrollView wrap = new ScrollView(this); wrap.addView(form);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("Карточка персонажа").setView(wrap)
                .setNegativeButton("Отмена", null).setPositiveButton("Добавить", null).create();
        d.setOnShowListener(v -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x -> {
            if (val(name).isBlank()) { name.setError("Нужно имя"); return; }
            d.dismiss(); accept.accept(new Story.Person(val(name), val(age), val(job), val(notes)));
        }));
        d.show();
    }
    private void setup() {
        page("setup", "Новая новелла");
        ArrayList<Story.Person> cast = new ArrayList<>();
        EditText title = field(body, "Название", "", false);
        label(body, "Персонажи");
        Spinner player = new Spinner(this); body.addView(player);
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
        button(body, "Из библиотеки", () -> {
            if (library.isEmpty()) { toast("В библиотеке ещё нет персонажей."); return; }
            String[] names = library.stream().map(Story.Person::name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Добавить в историю").setItems(names, (d,i) -> {
                add.accept(library.get(i));
            }).show();
        });
        button(body, "Добавить карточку / вставить текст", () -> personDialog(p -> {
            new AlertDialog.Builder(this).setMessage("Сохранить карточку и в общей библиотеке?")
                    .setPositiveButton("Да", (d,i) -> {
                        if (!library.contains(p)) {
                            library.add(p); if (!store()) { library.remove(p); toast("Библиотека не сохранилась."); }
                        }
                        add.accept(p);
                    })
                    .setNegativeButton("Только в новеллу", (d,i) -> { add.accept(p); }).show();
        }));
        button(body, "Убрать из этой новеллы", () -> {
            if (cast.isEmpty()) { toast("В новеллу пока никто не добавлен."); return; }
            String[] names = cast.stream().map(Story.Person::name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("Убрать персонажа из новеллы")
                    .setItems(names, (d,i) -> {
                        Story.Person keep = selected.get();
                        cast.remove(i);
                        refresh.accept(keep);
                    }).setNegativeButton("Отмена", null).show();
        });
        label(body, "Сеттинг");
        EditText era = field(body, "Эпоха", "", false), world = field(body, "Описание мира", "", true);
        label(body, "Отправная точка");
        EditText opening = field(body, "Напиши или вставь начало новеллы", "", true);
        button(body, "Сгенерировать сеттинг", () -> {
            String e=val(era), w=val(world), p=val(opening); Models.Settings c = active();
            if(c == null) return;
            run("Генерация сеттинга…", () -> models.world(c,e,w,p), out -> { era.setText(out.era()); world.setText(out.notes()); });
        });
        button(body, "Создать историю", () -> {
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
        });
    }
    private static String defaultModel(String p) {
        return Models.GROQ.equals(p) ? "openai/gpt-oss-120b" : Models.ROUTER.equals(p) ? "openrouter/free" : "";
    }
    private Models.Settings active() {
        String p = prefs.getString("provider", Models.DEMO);
        try { return new Models.Settings(p,prefs.getString("model." + p,defaultModel(p)), Models.DEMO.equals(p) ? "" : vault.read(p)); }
        catch (Exception e) { toast("Ключ не читается. Введи его заново в настройках."); return null; }
    }
    private void settings() {
        page("settings", "Модели");
        label(body, "В режиме «Демо» запросы не уходят в интернет. При выборе реального провайдера ему передаются данные истории, необходимые для генерации.");
        String p = prefs.getString("provider", Models.DEMO); Spinner choice = new Spinner(this); body.addView(choice);
        choice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,PROVIDERS));
        choice.setSelection(Math.max(0, Arrays.asList(PROVIDERS).indexOf(p)));
        EditText model = field(body, "ID модели", "", false), key = field(body,"Новый API-ключ", "",false);
        model.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setSaveEnabled(false);
        TextView info = label(body,"");
        choice.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> a) {}
            @Override public void onItemSelected(android.widget.AdapterView<?> a,View v,int pos,long id) {
                String s=PROVIDERS[pos]; boolean on=pos!=0;
                model.setEnabled(on); key.setEnabled(on); key.setText("");
                model.setText(prefs.getString("model."+s, defaultModel(s)));
                info.setText(!on ? "Демо не требует ключа." :
                        prefs.contains("api."+s) ? "Для этого провайдера сохранён ключ." : "Ключ ещё не сохранён.");
            }
        });
        button(body,"Сохранить", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (!Models.DEMO.equals(s) && val(model).isBlank()) { model.setError("Укажи ID модели"); return; }
            try {
                if (!Models.DEMO.equals(s)) vault.save(s,val(key));
                if (!prefs.edit().putString("provider",s).putString("model."+s,val(model)).commit())
                    throw new IOException("Настройки не сохранились.");
                toast("Провайдер сохранён."); home();
            } catch (Exception e) { toast("Не удалось сохранить настройки."); }
        });
        button(body,"Удалить сохранённый ключ", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (Models.DEMO.equals(s)) return;
            try { vault.remove(s); info.setText("Ключ не сохранён."); key.setText(""); }
            catch (Exception e) { toast("Не удалось удалить ключ."); }
        });
        button(body,"Проверить подключение", () -> {
            String s = PROVIDERS[choice.getSelectedItemPosition()];
            if (Models.DEMO.equals(s)) { toast("Демо работает локально."); return; }
            try {
                String k = val(key).isBlank() ? vault.read(s) : val(key);
                Models.Settings c = new Models.Settings(s,val(model),k);
                run("Проверяю API…", () -> { models.check(c); return true; }, x -> toast("Модель ответила."));
            } catch (Exception e) { toast("Не удалось прочитать ключ. Введи его заново."); }
        });
    }
    private void chat(Story s) {
        page("chat",s.title); current=s;
        button(body,"Скачать .txt", () -> export(s));
        TextView prose = label(body, s.narrative());
        prose.setLineSpacing(dp(2), 1.15f);
        if (!s.turns.isEmpty()) {
            label(body, "Следующий ход");
            List<String> options = s.turns.get(s.turns.size()-1).options();
            int i=0;
            for (String option : options) {
                label(body,(++i)+". "+option);
                LinearLayout r=row(body);
                button(r,"Отправить", () -> send(s,option));
                button(r,"Вставить в поле", () -> {
                    int a=composer.getSelectionStart(), b=composer.getSelectionEnd();
                    if (a<0 || b<0) a=b=composer.length();
                    composer.getText().replace(Math.min(a,b),Math.max(a,b),option);
                    composer.requestFocus();
                });
            }
        }
        LinearLayout fixed=row(root);
        composer=new EditText(this);
        composer.setHint("Ответ персонажа"); composer.setText(s.draft); composer.setMaxLines(5);
        composer.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        fixed.addView(composer,new LinearLayout.LayoutParams(0,-2,1));
        composer.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence x,int a,int c,int f) {}
            public void onTextChanged(CharSequence x,int a,int before,int count) {
                s.draft=x.toString(); if(!store()) composer.setError("Не удалось сохранить черновик");
            }
            public void afterTextChanged(Editable e) {}
        });
        button(fixed,"Отправить", () -> send(s,val(composer)));
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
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
    private void export(Story s) {
        pendingExport=s.exportText().getBytes(StandardCharsets.UTF_8);
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE,s.title.replaceAll("[/\\\\]", "_")+".txt");
        try { startActivityForResult(i,EXPORT); }
        catch (android.content.ActivityNotFoundException e) { pendingExport=null; toast("Нет приложения для сохранения файла."); }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=EXPORT) return;
        byte[] bytes=pendingExport; pendingExport=null;
        if (result!=RESULT_OK || data==null || data.getData()==null || bytes==null) return;
        try (OutputStream out=getContentResolver().openOutputStream(data.getData())) {
            if(out==null) throw new IOException(); out.write(bytes); toast("История сохранена.");
        } catch(Exception e) { toast("Не удалось записать файл."); }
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
