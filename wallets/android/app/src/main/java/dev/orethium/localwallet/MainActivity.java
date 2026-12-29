package dev.orethium.localwallet;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Button;
import android.widget.ScrollView;
import android.webkit.WebMessage;
import dev.orethium.wallet.OthWallet;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.os.PersistableBundle;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Collections;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String ORIGIN = "https://appassets.androidplatform.net/";
    private static final String PAGE = ORIGIN + "index.html";
    private WebView web;
    private CancellationSignal prompt;
    private boolean foreground;
    private Vault bridge;
    private HardwareCheck check;
    private static final String ALIAS = "oth-hybrid-device-protection-v1";

    private static void protectWindow(android.view.Window window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        View root = window.getDecorView();
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 29) {
            root.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
    }

    // Filter the whole activity, including the isolated hardware test and the
    // signer's password field. An overlay may cover only the payment details.
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if ((event.getFlags() & MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0 ||
            (Build.VERSION.SDK_INT >= 29 &&
             (event.getFlags() & MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0)) return false;
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        protectWindow(getWindow());
        if ("dev.orethium.localwallet.QUALIFY_HARDWARE".equals(getIntent().getAction())) {
            String challenge = getIntent().getStringExtra("challenge");
            if (challenge == null || !challenge.matches("[A-F0-9]{12}")) {
                finish();
                return;
            }
            check = new HardwareCheck(challenge);
            return;
        }
        WebView.setWebContentsDebuggingEnabled(false);
        web = new WebView(this);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.rgb(11, 18, 35));
        frame.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.setBackgroundColor(Color.rgb(11, 18, 35));
        web.setSaveEnabled(false);
        web.setFilterTouchesWhenObscured(true);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= 35) {
            frame.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets edges = insets.getInsets(
                    android.view.WindowInsets.Type.systemBars() |
                    android.view.WindowInsets.Type.displayCutout() |
                    android.view.WindowInsets.Type.ime());
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return android.view.WindowInsets.CONSUMED;
            });
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                return assetsOnly(req.getUrl());
            }
        });
        bridge = new Vault();
        web.addJavascriptInterface(bridge, "OthNative");
        setContentView(frame);
        web.loadUrl(PAGE);
    }

    private WebResourceResponse assetsOnly(Uri url) {
        String raw = url.toString();
        if (raw.startsWith(ORIGIN)) {
            String name = raw.substring(ORIGIN.length());
            String type = null;
            switch (name) {
                case "index.html": type = "text/html"; break;
                case "wallet.css": type = "text/css"; break;
                case "wallet.js": type = "application/javascript"; break;
                case "oth.png": type = "image/png"; break;
                case "mark.svg": type = "image/svg+xml"; break;
                case "plex-400.woff2": case "plex-700.woff2": type = "font/woff2"; break;
            }
            if (type != null) {
                try {
                    return new WebResourceResponse(type, (name.endsWith(".woff2") || name.endsWith(".png")) ? null : "UTF-8",
                        200, "OK", Collections.singletonMap("Cache-Control", "no-store"), getAssets().open(name));
                } catch (IOException ignored) {}
            }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
            Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private boolean strongBiometricAvailable() {
        if (Build.VERSION.SDK_INT < 30) return false;
        BiometricManager manager = getSystemService(BiometricManager.class);
        return manager != null && manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    private static SecretKey newDeviceKey(String alias) throws java.security.GeneralSecurityException {
        if (Build.VERSION.SDK_INT < 30) throw new SecurityException("Unsupported device");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
            .setInvalidatedByBiometricEnrollment(true).build());
        return generator.generateKey();
    }

    private static void requireDevicePolicy(SecretKey key) throws java.security.GeneralSecurityException {
        if (Build.VERSION.SDK_INT < 30 || key == null) throw new SecurityException("Missing device key");
        KeyInfo info = (KeyInfo)SecretKeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
            .getKeySpec(key,KeyInfo.class);
        boolean hardware = Build.VERSION.SDK_INT >= 31
            ? info.getSecurityLevel() == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
              info.getSecurityLevel() == KeyProperties.SECURITY_LEVEL_STRONGBOX
            : info.isInsideSecureHardware();
        if (!hardware || info.getKeySize() != 256 ||
            info.getPurposes() != (KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT) ||
            !Arrays.equals(info.getBlockModes(), new String[]{KeyProperties.BLOCK_MODE_GCM}) ||
            !Arrays.equals(info.getEncryptionPaddings(), new String[]{KeyProperties.ENCRYPTION_PADDING_NONE}) ||
            !info.isUserAuthenticationRequired() || info.getUserAuthenticationValidityDurationSeconds() > 0 ||
            info.getUserAuthenticationType() != KeyProperties.AUTH_BIOMETRIC_STRONG ||
            !info.isUserAuthenticationRequirementEnforcedBySecureHardware())
            throw new SecurityException("Invalid device key policy");
    }

    // A separate, opt-in exercise. No WebView, vault, wallet keys, public addresses
    // or signing bridge are opened. The completion code is a local operator check.
    private final class HardwareCheck {
        private static final String TEST_ALIAS = "oth-disposable-device-check-v1";
        private final String challenge;
        private final Button run = new Button(MainActivity.this);
        private final TextView status = new TextView(MainActivity.this);
        private byte[] sample, ciphertext, iv;
        private KeyStore keystore;
        private CancellationSignal pending;

        HardwareCheck(String challenge) {
            this.challenge = challenge;
            LinearLayout content = new LinearLayout(MainActivity.this);
            content.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(24 * getResources().getDisplayMetrics().density);
            content.setPadding(pad, 3 * pad, pad, 3 * pad);
            status.setTextSize(16);
            status.setTextColor(Color.rgb(206,245,244));
            status.setTypeface(Typeface.MONOSPACE);
            content.addView(status);
            run.setFilterTouchesWhenObscured(true);
            if (Build.VERSION.SDK_INT >= 29) {
                run.setOnTouchListener((v, event) ->
                    (event.getFlags() & android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0);
            }
            run.setText("Run local check");
            run.setOnClickListener(v -> request(ciphertext == null));
            content.addView(run);
            Button exit = new Button(MainActivity.this);
            exit.setText("Close");
            exit.setOnClickListener(v -> finish());
            content.addView(exit);
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.setBackgroundColor(Color.rgb(11,18,35));
            scroll.addView(content);
            setContentView(scroll);
            if (strongBiometricAvailable()) {
                status.setText("ORETHIUM  /  DEVICE CHECK\n\nOnly continue if you started this test. "
                    + "Approve two biometric prompts to encrypt and decrypt random test data with a temporary key. "
                    + "This test never opens your wallet or sends funds.\n");
            } else {
                run.setEnabled(false);
                status.setText("DEVICE CHECK UNAVAILABLE\n\nRequires Android 11 or newer with a strong biometric enrolled.\n");
            }
        }

        private void request(boolean encrypt) {
            if (!foreground || pending != null || !run.isEnabled() || Build.VERSION.SDK_INT < 30) return;
            run.setEnabled(false);
            try {
                SecretKey key;
                if (encrypt) {
                    keystore = KeyStore.getInstance("AndroidKeyStore");
                    keystore.load(null);
                    key = newDeviceKey(TEST_ALIAS);
                    sample = new byte[32];
                    new java.security.SecureRandom().nextBytes(sample);
                } else {
                    key = (SecretKey)keystore.getKey(TEST_ALIAS,null);
                }
                requireDevicePolicy(key);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                if (encrypt) cipher.init(Cipher.ENCRYPT_MODE,key);
                else cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));
                CancellationSignal token = new CancellationSignal();
                pending = token;
                BiometricPrompt dialog = new BiometricPrompt.Builder(MainActivity.this)
                    .setTitle(encrypt ? "Encrypt test data" : "Decrypt test data")
                    .setSubtitle("Orethium device check only")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .setConfirmationRequired(true)
                    .setNegativeButton("Cancel",getMainExecutor(),(d,w) -> { if (token == pending) cancel(); })
                    .build();
                dialog.authenticate(new BiometricPrompt.CryptoObject(cipher),token,getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationError(int code,CharSequence reason) {
                            if (token == pending) cancel();
                        }
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            if (token != pending || !foreground) return;
                            pending = null;
                            try {
                                if (result.getCryptoObject() == null || result.getCryptoObject().getCipher() != cipher)
                                    throw new SecurityException("Session mismatch");
                                cipher.updateAAD(challenge.getBytes(StandardCharsets.US_ASCII));
                                if (encrypt) {
                                    ciphertext = cipher.doFinal(sample);
                                    iv = cipher.getIV();
                                    status.setText("ENCRYPTION COMPLETE\n\nApprove decryption to finish the check.\n");
                                    run.setText("Verify decryption");
                                    run.setEnabled(true);
                                } else {
                                    boolean matches = Arrays.equals(sample,cipher.doFinal(ciphertext));
                                    boolean removed = clear();
                                    status.setText(matches && removed ? "DEVICE CHECK PASSED\n\n" + challenge + "\n"
                                        : "DEVICE CHECK FAILED\n");
                                }
                            } catch (Exception rejected) { cancel(); }
                        }
                    });
            } catch (Exception rejected) { cancel(); }
        }

        private boolean clear() {
            run.setEnabled(false);
            CancellationSignal token = pending;
            pending = null;
            if (token != null) token.cancel();
            if (sample != null) Arrays.fill(sample,(byte)0);
            sample = ciphertext = iv = null;
            if (keystore == null) return true;
            try {
                keystore.deleteEntry(TEST_ALIAS);
                boolean removed = !keystore.containsAlias(TEST_ALIAS);
                keystore = null;
                return removed;
            } catch (Exception denied) { return false; }
        }

        void cancel() {
            if (keystore == null && pending == null && !run.isEnabled()) return;
            clear();
            status.setText("DEVICE CHECK STOPPED\n\nClose and start again from your trusted computer.\n");
        }
    }

    private final class Vault {
        private final SharedPreferences prefs = getSharedPreferences("local-vault", MODE_PRIVATE);
        // This is a password-encrypted backup. Retain the unwrapped outer
        // biometric layer only while this foreground session remains unlocked.
        private String authorizedBackup;
        private int activeRequest;
        private AlertDialog confirmation;

        private void finish(int id, String signed) {
            if (activeRequest != id) return;
            activeRequest = 0;
            if (confirmation != null) {
                confirmation.dismiss();
                confirmation = null;
            }
            if (foreground && web != null && PAGE.equals(web.getUrl())) {
                web.postWebMessage(new WebMessage("OTH:" + id + ":" + signed), Uri.parse(ORIGIN));
            }
        }
        void reset() {
            authorizedBackup = null;
            if (prompt != null) {
                CancellationSignal pending = prompt;
                prompt = null;
                pending.cancel();
            }
            if (activeRequest != 0) finish(activeRequest, "");
        }
        @JavascriptInterface public void lockTransfer() { runOnUiThread(this::reset); }
        @JavascriptInterface public void cancelTransfer(int id) {
            if (id > 0) runOnUiThread(() -> finish(id, ""));
        }
        @JavascriptInterface public void reviewTransfer(int id, String order) {
            if (id <= 0 || order == null || order.length() > 8192) return;
            runOnUiThread(() -> {
                if (!foreground || web == null || !PAGE.equals(web.getUrl()) ||
                    activeRequest != 0 || prompt != null) return;
                activeRequest = id;
                String backup = protectedVault() ? authorizedBackup : load();
                if (backup == null || backup.isEmpty()) { finish(id, ""); return; }
                byte[] data = ("[" + backup + "," + order + "]").getBytes(StandardCharsets.UTF_8);
                try {
                    byte[] review = OthWallet.handoff(new byte[0], data);
                    confirm(id, data, review);
                } catch (RuntimeException | LinkageError rejected) {
                    finish(id, "");
                }
            });
        }

        private void confirm(int id, byte[] data, byte[] review) {
            byte[] approved = Arrays.copyOf(review, 64 + data.length);
            System.arraycopy(data, 0, approved, 64, data.length);
            LinearLayout entries = new LinearLayout(MainActivity.this);
            entries.setOrientation(LinearLayout.VERTICAL);
            int pad = Math.round(20 * getResources().getDisplayMetrics().density);
            entries.setPadding(pad, pad, pad, pad);
            TextView details = new TextView(MainActivity.this);
            details.setText(new String(review, 64, review.length - 64, StandardCharsets.UTF_8));
            details.setTypeface(Typeface.MONOSPACE);
            details.setTextDirection(View.TEXT_DIRECTION_LTR);
            details.setTextSize(14);
            details.setTextColor(Color.WHITE);
            entries.addView(details);
            EditText password = new EditText(MainActivity.this);
            password.setHint("Wallet password");
            password.setSingleLine(true);
            password.setSaveEnabled(false);
            password.setFilterTouchesWhenObscured(true);
            if (Build.VERSION.SDK_INT >= 29) {
                password.setOnTouchListener((v,event) ->
                    (event.getFlags() & MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0);
            }
            password.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            password.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});
            entries.addView(password);
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.addView(entries);
            AlertDialog dialog = new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("RUST  /  HYBRID 04")
                .setView(scroll)
                .setNegativeButton("Cancel", (d,w) -> finish(id,""))
                .setPositiveButton("Sign request", null)
                .setOnCancelListener(d -> finish(id,"")).create();
            dialog.setOnDismissListener(d -> password.getText().clear());
            protectWindow(dialog.getWindow());
            confirmation = dialog;
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
            if (Build.VERSION.SDK_INT >= 29) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnTouchListener((v, event) ->
                    (event.getFlags() & android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0);
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                if (!foreground || confirmation != dialog || id != activeRequest ||
                    web == null || !PAGE.equals(web.getUrl()) || password.length() == 0) return;
                button.setEnabled(false);
                ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password.getText()));
                byte[] pass = new byte[encoded.remaining()];
                encoded.get(pass);
                encoded.clear();
                while (encoded.hasRemaining()) encoded.put((byte)0);
                password.getText().clear();
                password.setEnabled(false);
                Runnable job = () -> {
                    try {
                        byte[] result = OthWallet.handoff(pass, approved);
                        runOnUiThread(() -> {
                            // A previous native job may finish after cancellation or a page reload.
                            // A reused request number must never authorize a different dialog.
                            if (confirmation == dialog) finish(id, new String(result, StandardCharsets.UTF_8));
                        });
                    } catch (RuntimeException | LinkageError rejected) {
                        runOnUiThread(() -> { if (confirmation == dialog) finish(id, ""); });
                    } finally { Arrays.fill(pass, (byte)0); }
                };
                // Allocate enough stack for both software signature providers.
                new Thread(null, job, "oth-transfer", 4 * 1024 * 1024).start();
            });
        }

        private boolean canonical(String text, int length) {
            byte[] decoded = Base64.decode(text, Base64.NO_WRAP);
            return decoded.length == length && Base64.encodeToString(decoded, Base64.NO_WRAP).equals(text);
        }
        @JavascriptInterface public boolean protectedVault() { return prefs.contains("wrapped"); }
        @JavascriptInterface public String load() {
            return protectedVault() ? "" : prefs.getString("sealed", "");
        }
        @JavascriptInterface public boolean canProtect() {
            return strongBiometricAvailable();
        }
        @JavascriptInterface public void biometric(int request, boolean enroll) {
            if (request<=0) return;
            runOnUiThread(()->authenticate(request,enroll));
        }

        private void reply(int request,String sealed) {
            if (web!=null && foreground && PAGE.equals(web.getUrl())) web.evaluateJavascript(
                "window.othVaultResult && window.othVaultResult("+request+","+JSONObject.quote(sealed)+")",null);
        }
        // Only the password-encrypted backup crosses the bridge. The device key
        // must require strong biometric authorization for every AES operation.
        private void authenticate(int request,boolean enroll) {
            if (!foreground || web==null || !PAGE.equals(web.getUrl()) ||
                prompt!=null || activeRequest!=0 || !canProtect() ||
                enroll==protectedVault() || enroll!=prefs.contains("sealed")) {
                reply(request,"");
                return;
            }
            CancellationSignal token=new CancellationSignal();
            try {
                KeyStore store=KeyStore.getInstance("AndroidKeyStore");
                store.load(null);
                SecretKey key = enroll ? newDeviceKey(ALIAS) : (SecretKey)store.getKey(ALIAS,null);
                requireDevicePolicy(key);
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
                if (enroll) cipher.init(Cipher.ENCRYPT_MODE,key);
                else cipher.init(Cipher.DECRYPT_MODE,key,
                    new GCMParameterSpec(128,Base64.decode(prefs.getString("nonce",""),Base64.NO_WRAP)));
                BiometricPrompt auth=new BiometricPrompt.Builder(MainActivity.this)
                    .setTitle(enroll?"Protect Orethium vault":"Open Orethium vault")
                    .setSubtitle("Your separate wallet password will still be required.")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .setConfirmationRequired(true)
                    .setNegativeButton("Cancel",getMainExecutor(),(d,w)->{
                        if (prompt==token) { prompt=null; reply(request,""); }
                    }).build();
                prompt=token;
                auth.authenticate(new BiometricPrompt.CryptoObject(cipher),token,getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationError(int code,CharSequence detail) {
                            if (prompt==token) { prompt=null; reply(request,""); }
                        }
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            if (token!=prompt || !foreground) return;
                            prompt=null;
                            byte[] input=null,output=null;
                            try {
                                if (web==null || !PAGE.equals(web.getUrl()) || activeRequest!=0 ||
                                    result.getCryptoObject()==null || result.getCryptoObject().getCipher()!=cipher ||
                                    enroll==protectedVault()) throw new SecurityException("Invalid session");
                                input=enroll?prefs.getString("sealed","").getBytes(StandardCharsets.UTF_8):
                                    Base64.decode(prefs.getString("wrapped",""),Base64.NO_WRAP);
                                if (input.length<16 || input.length>528) throw new SecurityException("Invalid vault");
                                cipher.updateAAD(ALIAS.getBytes(StandardCharsets.UTF_8));
                                output=cipher.doFinal(input);
                                if (enroll) {
                                    // Replace in one commit, preserving the user's encrypted backup format.
                                    boolean ok=prefs.edit().putString("nonce",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
                                        .putString("wrapped",Base64.encodeToString(output,Base64.NO_WRAP))
                                        .remove("sealed").commit();
                                    reply(request,ok?"protected":"");
                                } else {
                                    authorizedBackup = new String(output, StandardCharsets.UTF_8);
                                    reply(request, authorizedBackup);
                                }
                            } catch (Exception denied) { reply(request,""); }
                            finally {
                                if(input!=null)Arrays.fill(input,(byte)0);
                                if(output!=null)Arrays.fill(output,(byte)0);
                            }
                        }
                    });
            } catch (Exception denied) { prompt=null; reply(request,""); }
        }
        @JavascriptInterface public synchronized boolean save(String json) {
            if (json == null || json.length() > 512 || prefs.contains("sealed") || protectedVault()) return false;
            try {
                JSONObject item = new JSONObject(json);
                int sealedBytes;
                switch (item.getString("format")) {
                    case "OTH-LOCAL-2-4": sealedBytes = 120; break;
                    case "OTH-LOCAL-2-3": sealedBytes = 96; break;
                    case "OTH-LOCAL-1": sealedBytes = 48; break;
                    default: return false;
                }
                if (item.length() != 5
                    || !item.getString("address").matches("OTH[A-Za-z2-7]{58}")
                    || !canonical(item.getString("iv"), 12) || !canonical(item.getString("salt"), 16)
                    || !canonical(item.getString("data"), sealedBytes)) return false;
                return prefs.edit().putString("sealed", json).commit();
            } catch (Exception ignored) { return false; }
        }
        @JavascriptInterface public boolean copy(String text) {
            if (text == null || text.getBytes(StandardCharsets.UTF_8).length > 65536) return false;
            runOnUiThread(() -> {
                if (!foreground || web == null || !PAGE.equals(web.getUrl())) return;
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                ClipData clip = ClipData.newPlainText("Orethium", text);
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
                clipboard.setPrimaryClip(clip);
            });
            return true;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        foreground=true;
    }
    @Override protected void onPause() {
        foreground=false;
        if (bridge != null) bridge.reset();
        if (check != null) check.cancel();
        if (web != null) web.evaluateJavascript("window.othLock && window.othLock()", null);
        super.onPause();
    }
    @Override protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("OthNative");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
