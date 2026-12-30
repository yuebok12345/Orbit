package org.telegram.ui.Wallet;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.ui.TwoStepVerificationActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Orbit custodial send, two stages like the reference: (1) pick a person from
// the chat list or type a @username, (2) amount + comment -> Send.
// Transfer path is the native internal-ledger one:
// account.getTmpPassword -> wallet.sendTransfer (2FA sheet reused via
// TwoStepVerificationActivity delegate 3).
public class OrbitSendFragment extends BaseFragment {

    private EditText usernameEdit;
    private EditText amountEdit;
    private EditText commentEdit;
    private TextView recipientInfo;
    private TextView balanceInfo;
    private TextView backBtn;
    private ListView peopleList;
    private ButtonWithCounterView primaryButton;
    private LinearLayout stagePick, stageAmount;

    private final List<TLRPC.User> shown = new ArrayList<>();
    private BaseAdapter peopleAdapter;
    private TLRPC.User recipient;
    private boolean resolving;

    public OrbitSendFragment() {
    }

    @Override
    public View createView(Context context) {
        actionBar.setAddToContainer(false);
        fragmentView = new FrameLayout(context);
        ((FrameLayout) fragmentView).setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        try {
            actionBar.setTitle(LocaleController.getString(R.string.WalletSend));
        } catch (Throwable ignore) {
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        ((FrameLayout) fragmentView).addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(10), dp(20), dp(24));
        scroll.addView(content, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // ================= stage 1: pick a person =================
        stagePick = new LinearLayout(context);
        stagePick.setOrientation(LinearLayout.VERTICAL);
        content.addView(stagePick, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        stagePick.addView(label(context, "Отправить OrbitTon", true, 2));
        stagePick.addView(label(context, "Выберите человека или введите @username", false, 12));

        usernameEdit = new EditText(context);
        usernameEdit.setHint("Поиск");
        usernameEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        usernameEdit.setSingleLine(true);
        usernameEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        usernameEdit.setBackground(fieldBg());
        usernameEdit.setPadding(dp(14), 0, dp(14), 0);
        usernameEdit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        stagePick.addView(usernameEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(50), 0, 10, 0, 0));
        usernameEdit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                resolveTyped();
                return true;
            }
            return false;
        });
        usernameEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { rebuildPeople(); }
        });

        peopleList = new ListView(context);
        peopleList.setDivider(null);
        peopleList.setDividerHeight(0);
        peopleList.setScrollingCacheEnabled(false);
        peopleAdapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int position) { return shown.get(position); }
            @Override public long getItemId(int position) { return shown.get(position).id; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                return peopleRow(context, shown.get(position));
            }
        };
        peopleList.setAdapter(peopleAdapter);
        peopleList.setOnItemClickListener((p, v, pos, id) -> acceptRecipient(shown.get(pos)));
        // height bounded: keep it inside the stage
        stagePick.addView(peopleList, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(280), 0, 8, 0, 0));

        // ================= stage 2: amount =================
        stageAmount = new LinearLayout(context);
        stageAmount.setOrientation(LinearLayout.VERTICAL);
        stageAmount.setVisibility(View.GONE);
        content.addView(stageAmount, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        recipientInfo = label(context, "", true, 2);
        stageAmount.addView(recipientInfo);

        amountEdit = new EditText(context);
        amountEdit.setHint("0.00");
        amountEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
        amountEdit.setSingleLine(true);
        amountEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amountEdit.setBackground(fieldBg());
        amountEdit.setPadding(dp(14), 0, dp(14), 0);
        stageAmount.addView(amountEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(60), 0, 10, 0, 0));

        balanceInfo = label(context, "", false, 4);
        stageAmount.addView(balanceInfo);

        commentEdit = new EditText(context);
        commentEdit.setHint("комментарий (необязательно)");
        commentEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        commentEdit.setSingleLine(true);
        commentEdit.setBackground(fieldBg());
        commentEdit.setPadding(dp(14), 0, dp(14), 0);
        stageAmount.addView(commentEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(50), 0, 14, 0, 0));

        // ================= buttons =================
        primaryButton = new ButtonWithCounterView(context, getResourceProvider());
        primaryButton.setRound();
        primaryButton.setText(LocaleController.getString(R.string.WalletSend));
        primaryButton.setOnClickListener(v -> {
            if (stagePick.getVisibility() == View.VISIBLE) {
                if (recipient == null) {
                    resolveTyped();
                    return;
                }
                showStage(false);
            } else {
                send();
            }
        });
        content.addView(primaryButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(52), 0, 22, 0, 4));

        backBtn = pill(context, "Назад");
        backBtn.setVisibility(View.GONE);
        backBtn.setOnClickListener(v -> {
            recipient = null;
            showStage(true);
        });
        content.addView(backBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(50), 0, 10, 0, 4));

        showStage(true);
        rebuildPeople();
        updateBalance();
        AndroidUtilities.runOnUIThread(() -> {
            try { if (fragmentView != null) fragmentView.requestFocus(); } catch (Throwable ignore) {}
        }, 220);
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateBalance();
    }

    // ================= widgets =================

    private int dp(float v) {
        return AndroidUtilities.dp(v);
    }

    private TextView label(Context context, String text, boolean big, int top) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, big ? 16 : 13);
        tv.setTextColor(big ? Color.WHITE : 0xAAFFFFFF);
        tv.setPadding(0, dp(top), 0, 0);
        return tv;
    }

    private GradientDrawable fieldBg() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputField));
        d.setCornerRadius(dp(12));
        return d;
    }

    private TextView pill(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
        GradientDrawable d = new GradientDrawable();
        d.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputField));
        d.setCornerRadius(dp(25));
        tv.setBackground(d);
        return tv;
    }

    private View peopleRow(Context context, TLRPC.User user) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(10), dp(6), dp(10));

        TextView circle = new TextView(context);
        String name = user.first_name == null || user.first_name.isEmpty()
                ? (user.username == null || user.username.isEmpty() ? "?" : user.username)
                : user.first_name;
        circle.setText(name.substring(0, 1).toUpperCase(Locale.getDefault()));
        circle.setTextColor(Color.WHITE);
        circle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        circle.setGravity(Gravity.CENTER);
        int[] palette = {0xFF7E57C2, 0xFF29B6F6, 0xFF26A69A, 0xFFEF5350, 0xFF5C6BC0, 0xFFFFA726, 0xFF66BB6A, 0xFFEC407A};
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(palette[(int) Math.abs(user.id % palette.length)]);
        circle.setBackground(bg);
        row.addView(circle, LayoutHelper.createLinear(dp(42), dp(42), 16, 0, 0, 0));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText(name);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        title.setTextColor(Color.WHITE);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (user.username != null && !user.username.isEmpty()) {
            TextView sub = new TextView(context);
            sub.setText("@" + user.username);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            sub.setTextColor(0x99FFFFFF);
            texts.addView(sub, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        row.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1.0f, 12, 0, 0, 0));
        return row;
    }

    // ================= stage 1 =================

    private void rebuildPeople() {
        shown.clear();
        try {
            String f = usernameEdit.getText().toString().trim().toLowerCase(Locale.US);
            if (f.startsWith("@")) f = f.substring(1);
            Map<Long, TLRPC.User> all = MessagesController.getInstance(UserConfig.selectedAccount).getUsers();
            List<TLRPC.User> users = new ArrayList<>(all.values());
            users.sort((a, b) -> Long.compare(b.id, a.id));
            for (TLRPC.User u : users) {
                if (u == null || u.id <= 0 || deleted(u)) continue;
                if (f.isEmpty()
                        || (u.username != null && u.username.toLowerCase(Locale.US).contains(f))
                        || (u.first_name != null && u.first_name.toLowerCase(Locale.US).contains(f))
                        || (u.phone != null && u.phone.contains(f))) {
                    shown.add(u);
                }
                if (shown.size() >= 50) break;
            }
        } catch (Throwable ignore) {
        }
        if (peopleAdapter != null) peopleAdapter.notifyDataSetChanged();
    }

    private static boolean deleted(TLRPC.User u) {
        return false;
    }

    private void resolveTyped() {
        String value = usernameEdit.getText().toString().trim();
        if (value.startsWith("@")) value = value.substring(1);
        if (value.isEmpty()) {
            AndroidUtilities.shakeViewSpring(usernameEdit, -dp(10));
            return;
        }
        rebuildPeople();
        if (!shown.isEmpty()) {
            acceptRecipient(shown.get(0));
            return;
        }
        final String uname = value.toLowerCase(Locale.US);
        final MessagesController mc = MessagesController.getInstance(UserConfig.selectedAccount);
        resolving = true;
        primaryButton.setLoading(true);
        mc.getUserNameResolver().resolve(uname, peerId -> AndroidUtilities.runOnUIThread(() -> {
            resolving = false;
            if (fragmentView == null || getParentActivity() == null) return;
            primaryButton.setLoading(false);
            TLRPC.User u = (peerId == null || peerId <= 0) ? null : mc.getUser(peerId);
            if (u == null) {
                BulletinFactory.global().createErrorBulletin("Пользователь не найден").show();
                return;
            }
            acceptRecipient(u);
        }));
    }

    private void acceptRecipient(TLRPC.User user) {
        if (user == null || user.id <= 0) return;
        recipient = user;
        rebuildPeople();
        String name = user.first_name == null ? "" : user.first_name;
        String uname = user.username == null ? "" : " (@" + user.username + ")";
        recipientInfo.setText("Кому" + ": " + name + uname);
        showStage(false);
    }

    private void showStage(boolean pick) {
        stagePick.setVisibility(pick ? View.VISIBLE : View.GONE);
        stageAmount.setVisibility(pick ? View.GONE : View.VISIBLE);
        backBtn.setVisibility(pick ? View.GONE : View.VISIBLE);
        primaryButton.setText(pick
                ? "Далее"
                : LocaleController.getString(R.string.WalletSend));
        if (!pick) {
            updateBalance();
            AndroidUtilities.runOnUIThread(() -> {
                try { if (amountEdit != null) amountEdit.requestFocus(); } catch (Throwable ignore) {}
            }, 120);
        }
    }

    // ================= stage 2 =================

    private void updateBalance() {
        try {
            long nano = GramWallet.getInstance(UserConfig.selectedAccount).getBalance();
            if (balanceInfo != null) {
                balanceInfo.setText(String.format(Locale.getDefault(), "Доступно: %.2f GRAM", nano / 1e9));
            }
        } catch (Throwable ignore) {
        }
    }

    private void send() {
        if (recipient == null || primaryButton.isLoading()) return;
        final GramWallet wallet = GramWallet.getInstance(UserConfig.selectedAccount);
        final long balance = wallet.getBalance();
        final double grams;
        try {
            grams = Double.parseDouble(amountEdit.getText().toString().trim().replace(",", "."));
        } catch (Exception e) {
            AndroidUtilities.shakeViewSpring(amountEdit, -dp(10));
            return;
        }
        final long nanos = Math.round(grams * 1_000_000_000L);
        if (nanos <= 0 || nanos > balance) {
            AndroidUtilities.shakeViewSpring(amountEdit, -dp(10));
            BulletinFactory.global().createErrorBulletin("Недостаточно средств").show();
            return;
        }
        final String comment = commentEdit.getText().toString().trim();
        primaryButton.setLoading(true);
        final TwoStepVerificationActivity confirm = new TwoStepVerificationActivity();
        confirm.setDelegateString(LocaleController.getString(R.string.AppName));
        confirm.setDelegate(3, srp -> wallet.tmpPasswordAndSendCustodial(recipient, nanos, comment, srp, error -> {
            confirm.needHideProgress();
            confirm.finishFragment();
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) return;
                primaryButton.setLoading(false);
                if (error == null || error.isEmpty()) {
                    BulletinFactory.global().createSuccessBulletin("Отправлено!").show();
                    finishFragment();
                } else {
                    BulletinFactory.global().showForError(error);
                }
            });
        }));
        presentFragment(confirm, false, true);
    }
}
