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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserNameResolver;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.ui.TwoStepVerificationActivity;

import java.util.Locale;
import java.util.Map;

// Orbit custodial send: step 1 picks the person (@username or any peer already
// loaded from chats), step 2 asks for the amount. Native internal-ledger path:
// account.getTmpPassword -> wallet.sendTransfer; 2FA sheet reused.
public class OrbitSendFragment extends BaseFragment {

    private LinearLayout stagePick;
    private LinearLayout stageAmount;
    private EditText usernameEdit;
    private EditText amountEdit;
    private EditText commentEdit;
    private TextView recipientInfo;
    private TextView balanceInfo;
    private TextView backBtn;
    private ButtonWithCounterView primaryButton;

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

        // ---- stage 1: recipient ----
        stagePick = new LinearLayout(context);
        stagePick.setOrientation(LinearLayout.VERTICAL);
        content.addView(stagePick, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        stagePick.addView(label(context, "Кому отправить OrbitTon?", true, 2));
        stagePick.addView(label(context, "Введите @username получателя", false, 14));

        usernameEdit = new EditText(context);
        usernameEdit.setHint("@username");
        usernameEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        usernameEdit.setSingleLine(true);
        usernameEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        usernameEdit.setBackground(fieldBg());
        usernameEdit.setPadding(dp(14), 0, dp(14), 0);
        usernameEdit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        stagePick.addView(usernameEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(50), 0, 10, 0, 0));
        usernameEdit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                findRecipient();
                return true;
            }
            return false;
        });

        // ---- stage 2: amount ----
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

        primaryButton = new ButtonWithCounterView(context, getResourceProvider());
        primaryButton.setRound();
        primaryButton.setText(LocaleController.getString(R.string.WalletSend, "Отправить"));
        primaryButton.setOnClickListener(v -> {
            if (stagePick.getVisibility() == View.VISIBLE) {
                findRecipient();
            } else {
                send();
            }
        });
        content.addView(primaryButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(52), 0, 22, 0, 4));

        backBtn = pill(context, "Назад");
        backBtn.setVisibility(View.GONE);
        backBtn.setOnClickListener(v -> showStage(true));
        content.addView(backBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, dp(50), 0, 10, 0, 4));

        amountEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) { updateBalance(); }
        });

        updateBalance();
        AndroidUtilities.runOnUIThread(() -> {
            try { if (usernameEdit != null) usernameEdit.requestFocus(); } catch (Throwable ignore) {}
        }, 220);
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateBalance();
    }

    // ---- widgets ----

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

    private void showStage(boolean pick) {
        stagePick.setVisibility(pick ? View.VISIBLE : View.GONE);
        stageAmount.setVisibility(pick ? View.GONE : View.VISIBLE);
        backBtn.setVisibility(pick ? View.GONE : View.VISIBLE);
    }

    private void updateBalance() {
        try {
            long nano = GramWallet.getInstance(UserConfig.selectedAccount).getBalance();
            if (balanceInfo != null) {
                balanceInfo.setText(String.format(Locale.getDefault(), "Баланс: %.2f GRAM", nano / 1e9));
            }
        } catch (Throwable ignore) {
        }
    }

    // ---- flow ----

    private void findRecipient() {
        if (resolving) return;
        String value = usernameEdit.getText().toString().trim();
        if (value.startsWith("@")) value = value.substring(1);
        if (value.isEmpty()) {
            AndroidUtilities.shakeViewSpring(usernameEdit, -dp(10));
            return;
        }
        final String uname = value.toLowerCase(Locale.US);
        final MessagesController mc = MessagesController.getInstance(UserConfig.selectedAccount);

        TLRPC.User found = mc.getUser(uname);
        if (found == null) {
            try {
                for (Map.Entry<Long, TLRPC.User> e : mc.getUsers().entrySet()) {
                    TLRPC.User u = e.getValue();
                    if (u == null || u.id <= 0) continue;
                    if (uname.equalsIgnoreCase(u.username) || uname.equalsIgnoreCase(u.first_name)) {
                        found = u;
                        break;
                    }
                }
            } catch (Throwable ignore) {
            }
        }
        if (found != null) {
            acceptRecipient(found);
            return;
        }
        resolving = true;
        primaryButton.setLoading(true);
        mc.getUserNameResolver().resolve(uname, peerId ->
                AndroidUtilities.runOnUIThread(() -> {
                    resolving = false;
                    if (fragmentView == null || getParentActivity() == null || isDestroying()) return;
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
        recipient = user;
        String name = user.first_name == null ? "" : user.first_name;
        String uname = user.username == null ? "" : " (@" + user.username + ")";
        recipientInfo.setText("Получатель" + ": " + name + uname);
        showStage(false);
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
                if (getParentActivity() == null || isDestroying()) return;
                primaryButton.setLoading(false);
                if (error == null || error.isEmpty()) {
                    BulletinFactory.global().createSuccessBulletin("Отправлено!").show();
                    closeFragment();
                } else {
                    BulletinFactory.global().showForError(error);
                }
            });
        }));
        presentFragment(confirm, false, true);
    }
}
