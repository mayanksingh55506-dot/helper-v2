package com.devicehistory.helper;

import android.app.admin.DevicePolicyManager;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_SMS_ROLE = 1042;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(48, 64, 48, 48);

        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        boolean isOwner = dpm != null && dpm.isDeviceOwnerApp(getPackageName());
        String defaultSms = Telephony.Sms.getDefaultSmsPackage(this);
        boolean isDefaultSms = getPackageName().equals(defaultSms);

        TextView tv = new TextView(this);
        tv.setTextSize(16f);
        tv.setText(
            "Device History Helper v4.0 (SMS + MMS Ready)\n\n" +
            "Device Owner : " + (isOwner ? "ACTIVE" : "NOT SET") + "\n" +
            "Default SMS  : " + (isDefaultSms ? "THIS APP" : String.valueOf(defaultSms)) + "\n\n" +
            "Ready for ADB Python Suite commands."
        );
        layout.addView(tv);
        setContentView(layout);

        if (getIntent() != null && getIntent().getBooleanExtra("request_sms_role", false)) {
            requestDefaultSmsRole();
        }
    }

    private void requestDefaultSmsRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager rm = getSystemService(RoleManager.class);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS) && !rm.isRoleHeld(RoleManager.ROLE_SMS)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_SMS), REQ_SMS_ROLE);
            }
        } else {
            Intent intent = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
            intent.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
            startActivity(intent);
        }
    }
}
