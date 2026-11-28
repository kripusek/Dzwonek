package pl.dzwonek.app;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class MailComposer {
    private final MainActivity activity;
    private final SchoolSession session;
    private final Executor executor;
    private final BooleanSupplier active;
    private final Runnable sent;
    private final LinkedHashMap<String, SynergiaClient.Recipient> selected = new LinkedHashMap<>();
    private TextView recipientText;
    private AlertDialog compose;
    private String replyId;

    MailComposer(MainActivity activity, SchoolSession session, Executor executor, BooleanSupplier active, Runnable sent) {
        this.activity = activity;
        this.session = session;
        this.executor = executor;
        this.active = active;
        this.sent = sent;
    }

    void open(String id, String topic, String sender) {
        if (id == null) { show(""); return; }
        replyId = id;
        work(() -> session.replyRecipient(id, sender), recipient -> {
            selected.put(recipient.id(), recipient);
            show(topic.regionMatches(true, 0, "Re:", 0, 3) ? topic : "Re: " + topic);
        }, ignored -> toast("Odpowiedź jest niedostępna. Sprawdź wiadomość w Librusie."));
    }

    private void show(String topic) {
        var list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        list.setPadding(padding, 0, padding, padding);
        var scroll = new ScrollView(activity);
        scroll.addView(list);
        recipientText = new TextView(activity);
        list.addView(recipientText);
        updateRecipients();
        if (replyId == null) {
            var add = new Button(activity);
            add.setText("Dodaj odbiorców");
            add.setOnClickListener(view -> chooseGroup());
            list.addView(add);
            var remove = new Button(activity);
            remove.setText("Wyczyść odbiorców");
            remove.setOnClickListener(view -> { selected.clear(); updateRecipients(); });
            list.addView(remove);
        }
        var subject = field("Temat", 220, false);
        subject.setText(topic);
        var content = field("Treść wiadomości", 12000, true);
        list.addView(subject);
        list.addView(content);
        compose = new AlertDialog.Builder(activity).setTitle(replyId == null ? "Nowa wiadomość" : "Odpowiedz")
                .setView(scroll).setNegativeButton("Anuluj", null).setPositiveButton("Sprawdź i wyślij", null).create();
        compose.setOnShowListener(ignored -> compose.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String title = subject.getText().toString().strip(), message = content.getText().toString().strip();
            if (selected.isEmpty()) { toast("Wybierz odbiorcę."); return; }
            if (title.isEmpty()) { subject.setError("Wpisz temat."); return; }
            if (message.isEmpty()) { content.setError("Wpisz treść wiadomości."); return; }
            var recipients = new ArrayList<>(selected.values());
            new AlertDialog.Builder(activity).setTitle("Wysłać wiadomość?")
                    .setMessage(titles() + "\n\n" + title).setNegativeButton("Wróć", null)
                    .setPositiveButton("Wyślij", (dialog, which) -> send(recipients, title, message)).show();
        }));
        compose.show();
    }

    private EditText field(String label, int limit, boolean multiline) {
        var input = new EditText(activity);
        input.setHint(label);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multiline) input.setMinLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        return input;
    }

    private void chooseGroup() {
        work(session::recipientGroups, groups -> {
            if (!compose.isShowing()) return;
            if (groups.isEmpty()) { toast("Librus nie udostępnia grup odbiorców."); return; }
            new AlertDialog.Builder(activity).setTitle("Grupa odbiorców")
                    .setItems(groups.stream().map(Object::toString).toArray(String[]::new),
                            (dialog, index) -> chooseRecipients(groups.get(index)))
                    .setNegativeButton("Anuluj", null).show();
        }, ignored -> toast("Nie udało się pobrać grup odbiorców."));
    }

    private void chooseRecipients(SynergiaClient.Recipients group) {
        work(() -> session.recipients(group.id()), recipients -> {
            if (!compose.isShowing()) return;
            if (recipients.isEmpty()) { toast("Brak odbiorców w tej grupie."); return; }
            boolean[] checks = new boolean[recipients.size()];
            for (int i = 0; i < checks.length; i++) checks[i] = selected.containsKey(recipients.get(i).id());
            new AlertDialog.Builder(activity).setTitle(group.name())
                    .setMultiChoiceItems(recipients.stream().map(Object::toString).toArray(String[]::new),
                            checks, (dialog, index, checked) -> checks[index] = checked)
                    .setPositiveButton("Zastosuj", (dialog, which) -> {
                        var next = new LinkedHashMap<>(selected);
                        for (int i = 0; i < checks.length; i++) {
                            var recipient = recipients.get(i);
                            if (checks[i]) next.put(recipient.id(), recipient); else next.remove(recipient.id());
                        }
                        if (next.size() > 30) { toast("Możesz wybrać do 30 odbiorców."); return; }
                        selected.clear();
                        selected.putAll(next);
                        updateRecipients();
                    }).setNegativeButton("Anuluj", null).show();
        }, ignored -> toast("Nie udało się pobrać odbiorców tej grupy."));
    }

    private String titles() {
        return selected.values().stream().map(SynergiaClient.Recipient::name).collect(java.util.stream.Collectors.joining(", "));
    }

    private void updateRecipients() { recipientText.setText(selected.isEmpty() ? "Wybierz odbiorców" : titles()); }

    private void send(ArrayList<SynergiaClient.Recipient> recipients, String title, String content) {
        var button = compose.getButton(AlertDialog.BUTTON_POSITIVE);
        button.setEnabled(false);
        compose.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        compose.setCancelable(false);
        work(() -> { session.send(replyId, recipients, title, content); return null; }, ignored -> {
            compose.dismiss();
            toast("Wysłano wiadomość.");
            sent.run();
        }, error -> {
            compose.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
            compose.setCancelable(true);
            boolean uncertain = error instanceof SynergiaClient.SendUncertain;
            button.setEnabled(!uncertain);
            toast(uncertain ? "Librus nie potwierdził wysyłki. Sprawdź folder Wysłane."
                    : "Wiadomość nie została wysłana. Sprawdź sesję lub użyj skrzynki Librusa.");
        });
    }

    private <T> void work(Callable<T> operation, Consumer<T> success, Consumer<Exception> failure) {
        executor.execute(() -> {
            try {
                T output = operation.call();
                activity.runOnUiThread(() -> { if (active.getAsBoolean()) success.accept(output); });
            } catch (Exception error) {
                activity.runOnUiThread(() -> { if (active.getAsBoolean()) failure.accept(error); });
            }
        });
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_LONG).show(); }
}
