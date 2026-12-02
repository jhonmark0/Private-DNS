package com.privatedns.app;

import android.content.Context;
import android.content.SharedPreferences;

final class Settings {
    private static final String PREFS = "private_dns";
    private static final String KEY_ONE = "dns_1";
    private static final String KEY_TWO = "dns_2";

    private Settings() {
    }

    static String[] getServers(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String one = prefs.getString(KEY_ONE, "");
        String two = prefs.getString(KEY_TWO, "");
        if (one == null || one.length() == 0) {
            return two == null || two.length() == 0 ? new String[0] : new String[]{two};
        }
        return two == null || two.length() == 0 ? new String[]{one} : new String[]{one, two};
    }

    static void saveServers(Context context, String[] servers) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        editor.putString(KEY_ONE, servers.length > 0 ? servers[0] : "");
        editor.putString(KEY_TWO, servers.length > 1 ? servers[1] : "");
        editor.apply();
    }
}
