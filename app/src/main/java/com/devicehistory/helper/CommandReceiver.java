package com.devicehistory.helper;

import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class CommandReceiver extends BroadcastReceiver {
    private static final String RESULT_PATH = "/sdcard/Download/dh_payload/last_result.json";
    private static final String GOOGLE_MESSAGES_PKG = "com.google.android.apps.messaging";

    @Override
    public void onReceive(final Context context, final Intent intent) {
        final PendingResult pendingResult = goAsync();
        final String cmd = intent.getStringExtra("cmd");
        final String reqId = intent.getStringExtra("req_id");

        new Thread(() -> {
            JSONObject out = new JSONObject();
            try {
                out.put("req_id", reqId != null ? reqId : "");
                out.put("cmd", cmd != null ? cmd : "");

                if ("set_time".equals(cmd)) {
                    long epochMs = intent.getLongExtra("epoch_ms", 0L);
                    DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
                    ComponentName admin = new ComponentName(context, AdminReceiver.class);
                    boolean ok = false;
                    if (dpm != null && dpm.isDeviceOwnerApp(context.getPackageName()) && epochMs > 0) {
                        ok = dpm.setTime(admin, epochMs);
                    }
                    out.put("ok", ok);
                    out.put("epoch_ms", epochMs);

                } else if ("import_contacts".equals(cmd)) {
                    String path = intent.getStringExtra("file");
                    int ins = importContacts(context, path);
                    out.put("ok", true);
                    out.put("inserted", ins);

                } else if ("import_calls".equals(cmd)) {
                    String path = intent.getStringExtra("file");
                    int ins = importCalls(context, path);
                    out.put("ok", true);
                    out.put("inserted", ins);

                } else if ("set_default_sms".equals(cmd)) {
                    boolean enable = intent.getBooleanExtra("enable", true);
                    boolean ok = switchDefaultSms(context, enable);
                    out.put("ok", ok);
                    out.put("default_sms", Telephony.Sms.getDefaultSmsPackage(context));

                } else if ("import_sms".equals(cmd)) {
                    String path = intent.getStringExtra("file");
                    int ins = importSms(context, path);
                    out.put("ok", true);
                    out.put("inserted", ins);

                } else if ("import_mms".equals(cmd)) {
                    String path = intent.getStringExtra("file");
                    int ins = importMms(context, path);
                    out.put("ok", true);
                    out.put("inserted", ins);

                } else {
                    out.put("ok", false);
                    out.put("error", "unknown_cmd");
                }
            } catch (Exception e) {
                try {
                    out.put("ok", false);
                    out.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
                } catch (Exception ignored) {}
            } finally {
                writeResult(out.toString());
                pendingResult.finish();
            }
        }).start();
    }

    private int resolveSubId(Context context, int simSlot) {
        try {
            SubscriptionManager sm = (SubscriptionManager) context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (sm != null) {
                List<SubscriptionInfo> list = sm.getActiveSubscriptionInfoList();
                if (list != null) {
                    for (SubscriptionInfo info : list) {
                        if (info.getSimSlotIndex() == simSlot) {
                            return info.getSubscriptionId();
                        }
                    }
                    if (!list.isEmpty()) {
                        return list.get(0).getSubscriptionId();
                    }
                }
            }
        } catch (SecurityException ignored) {
        }
        return SubscriptionManager.getDefaultSubscriptionId();
    }

    private boolean switchDefaultSms(Context context, boolean enable) {
        String targetPkg = enable ? context.getPackageName() : GOOGLE_MESSAGES_PKG;
        String current = Telephony.Sms.getDefaultSmsPackage(context);
        if (targetPkg.equals(current)) {
            return true;
        }
        // Trigger RoleManager / Default SMS prompt via MainActivity if enabling
        if (enable) {
            Intent i = new Intent(context, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra("request_sms_role", true);
            context.startActivity(i);
            try { Thread.sleep(1800); } catch (InterruptedException ignored) {}
            return context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context));
        } else {
            Intent i = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, targetPkg);
            context.startActivity(i);
            return true;
        }
    }

    private int importContacts(Context context, String filePath) throws Exception {
        JSONArray arr = new JSONArray(readFile(filePath));
        ContentResolver cr = context.getContentResolver();
        int count = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String name = o.optString("name", "");
            String number = o.optString("number", "");
            if (number.isEmpty()) continue;

            ArrayList<ContentProviderOperation> ops = new ArrayList<>();
            ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build());
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                    .build());
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build());
            cr.applyBatch(ContactsContract.AUTHORITY, ops);
            count++;
        }
        return count;
    }

    private int importCalls(Context context, String filePath) throws Exception {
        JSONArray arr = new JSONArray(readFile(filePath));
        ContentResolver cr = context.getContentResolver();
        int sim1SubId = resolveSubId(context, 0);
        ContentValues[] batch = new ContentValues[arr.length()];

        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            ContentValues cv = new ContentValues();
            cv.put(CallLog.Calls.NUMBER, o.optString("number", ""));
            cv.put(CallLog.Calls.DATE, o.optLong("date", System.currentTimeMillis()));
            cv.put(CallLog.Calls.DURATION, o.optInt("duration", 0));
            cv.put(CallLog.Calls.TYPE, o.optInt("type", CallLog.Calls.INCOMING_TYPE));
            cv.put(CallLog.Calls.NEW, 0);
            String cachedName = o.optString("name", "");
            if (!cachedName.isEmpty()) {
                cv.put(CallLog.Calls.CACHED_NAME, cachedName);
            }
            if (sim1SubId >= 0) {
                cv.put(CallLog.Calls.PHONE_ACCOUNT_ID, String.valueOf(sim1SubId));
            }
            batch[i] = cv;
        }
        return cr.bulkInsert(CallLog.Calls.CONTENT_URI, batch);
    }

    private int importSms(Context context, String filePath) throws Exception {
        JSONArray arr = new JSONArray(readFile(filePath));
        ContentResolver cr = context.getContentResolver();
        int sim1SubId = resolveSubId(context, 0);
        int inserted = 0;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            ContentValues cv = new ContentValues();
            cv.put(Telephony.Sms.ADDRESS, o.optString("address", ""));
            cv.put(Telephony.Sms.BODY, o.optString("body", ""));
            cv.put(Telephony.Sms.DATE, o.optLong("date", System.currentTimeMillis()));
            cv.put(Telephony.Sms.DATE_SENT, o.optLong("date", System.currentTimeMillis()));
            cv.put(Telephony.Sms.TYPE, o.optInt("type", Telephony.Sms.MESSAGE_TYPE_INBOX));
            cv.put(Telephony.Sms.READ, o.optInt("read", 1));
            cv.put(Telephony.Sms.SEEN, o.optInt("read", 1));
            if (sim1SubId >= 0) {
                cv.put(Telephony.Sms.SUBSCRIPTION_ID, sim1SubId);
            }
            Uri u = cr.insert(Telephony.Sms.CONTENT_URI, cv);
            if (u != null) inserted++;
        }
        return inserted;
    }

    /**
     * Injects standard MMS Media Messages (Banner JPG/PNG/GIF + caption text)
     * into Android Telephony.Mms provider so they appear natively inside Google Messages.
     */
    private int importMms(Context context, String filePath) throws Exception {
        JSONArray arr = new JSONArray(readFile(filePath));
        ContentResolver cr = context.getContentResolver();
        int sim1SubId = resolveSubId(context, 0);
        int inserted = 0;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String address = o.optString("address", "Vi-Offers");
            String text = o.optString("text", "");
            long dateSec = o.optLong("date_sec", System.currentTimeMillis() / 1000L);
            int msgBox = o.optInt("msg_box", Telephony.Mms.MESSAGE_BOX_INBOX);
            int read = o.optInt("read", 1);
            String mime = o.optString("mime", "image/jpeg");
            String mediaPath = o.optString("media_path", "");

            long threadId = Telephony.Threads.getOrCreateThreadId(context, Collections.singleton(address));

            // 1. Insert MMS PDU row
            ContentValues pdu = new ContentValues();
            pdu.put(Telephony.Mms.THREAD_ID, threadId);
            pdu.put(Telephony.Mms.DATE, dateSec);
            pdu.put(Telephony.Mms.DATE_SENT, dateSec);
            pdu.put(Telephony.Mms.MESSAGE_BOX, msgBox);
            pdu.put(Telephony.Mms.READ, read);
            pdu.put(Telephony.Mms.SEEN, read);
            pdu.put(Telephony.Mms.MESSAGE_TYPE, msgBox == Telephony.Mms.MESSAGE_BOX_SENT ? 128 : 132);
            pdu.put(Telephony.Mms.MMS_VERSION, 18);
            pdu.put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related");
            pdu.put(Telephony.Mms.TEXT_ONLY, 0);
            if (sim1SubId >= 0) {
                pdu.put(Telephony.Mms.SUBSCRIPTION_ID, sim1SubId);
            }

            Uri mmsUri = cr.insert(Telephony.Mms.CONTENT_URI, pdu);
            if (mmsUri == null) continue;
            long mmsId = ContentUris.parseId(mmsUri);

            // 2. Insert Address row (137 = FROM for inbox, 151 = TO for sent)
            Uri addrUri = Uri.parse("content://mms/" + mmsId + "/addr");
            ContentValues addrCv = new ContentValues();
            addrCv.put(Telephony.Mms.Addr.ADDRESS, address);
            addrCv.put(Telephony.Mms.Addr.TYPE, msgBox == Telephony.Mms.MESSAGE_BOX_SENT ? 151 : 137);
            addrCv.put(Telephony.Mms.Addr.CHARSET, 106);
            cr.insert(addrUri, addrCv);

            // 3. Insert Text Part
            Uri partUri = Uri.parse("content://mms/" + mmsId + "/part");
            if (!text.isEmpty()) {
                ContentValues txtCv = new ContentValues();
                txtCv.put(Telephony.Mms.Part.SEQ, 0);
                txtCv.put(Telephony.Mms.Part.CONTENT_TYPE, "text/plain");
                txtCv.put(Telephony.Mms.Part.CHARSET, 106);
                txtCv.put(Telephony.Mms.Part.CONTENT_ID, "<text0>");
                txtCv.put(Telephony.Mms.Part.TEXT, text);
                cr.insert(partUri, txtCv);
            }

            // 4. Insert Binary Media Part (JPG / PNG / GIF)
            File mediaFile = new File(mediaPath);
            if (mediaFile.exists() && mediaFile.isFile()) {
                ContentValues imgCv = new ContentValues();
                imgCv.put(Telephony.Mms.Part.SEQ, 1);
                imgCv.put(Telephony.Mms.Part.CONTENT_TYPE, mime);
                imgCv.put(Telephony.Mms.Part.NAME, mediaFile.getName());
                imgCv.put(Telephony.Mms.Part.CONTENT_ID, "<media1>");
                imgCv.put(Telephony.Mms.Part.CONTENT_LOCATION, mediaFile.getName());
                Uri insertedPart = cr.insert(partUri, imgCv);
                if (insertedPart != null) {
                    try (InputStream in = new FileInputStream(mediaFile);
                         OutputStream outStream = cr.openOutputStream(insertedPart)) {
                        if (outStream != null) {
                            byte[] buf = new byte[8192];
                            int len;
                            while ((len = in.read(buf)) > 0) {
                                outStream.write(buf, 0, len);
                            }
                        }
                    }
                }
            }
            inserted++;
        }
        return inserted;
    }

    private String readFile(String path) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private void writeResult(String json) {
        try {
            File f = new File(RESULT_PATH);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }
}
