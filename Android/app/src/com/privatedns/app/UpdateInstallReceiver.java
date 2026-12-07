package com.privatedns.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

public class UpdateInstallReceiver extends BroadcastReceiver {
    public static final String ACTION_INSTALL_STATUS = "com.privatedns.app.INSTALL_STATUS";
    private static final String LOG_TAG = "PrivateDNS.Update";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_INSTALL_STATUS.equals(intent.getAction())) return;

        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            if (confirmation == null) {
                Log.e(LOG_TAG, "Installer requested confirmation without a confirmation intent");
                Toast.makeText(context, "Open Android's installer to finish the update.", Toast.LENGTH_LONG).show();
                return;
            }
            confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(confirmation);
            return;
        }

        if (status != PackageInstaller.STATUS_SUCCESS) {
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Log.e(LOG_TAG, "Update installation failed: " + message);
            Toast.makeText(
                    context,
                    message == null || message.length() == 0
                            ? "Private DNS update could not be installed."
                            : "Update failed: " + message,
                    Toast.LENGTH_LONG
            ).show();
        }
    }
}
