package com.noderings.monitor;

import java.util.Locale;
import java.util.Set;

/**
 * Commands that never leave the server: account commands carry passwords, message commands are private.
 */
public final class CommandFilter {

    private static final Set<String> PRIVATE = Set.of(
            "login", "log", "l", "register", "reg", "unregister", "unreg", "changepassword", "changepass", "changepw",
            "cp", "authme", "nlogin", "premium", "cracked", "email", "2fa", "totp", "otp", "captcha", "pin", "password",
            "recovery",
            "msg", "tell", "w", "whisper", "m", "t", "pm", "dm", "r", "reply", "er", "etell", "emsg", "ewhisper", "mail",
            // This plugin's own command can carry the server token.
            "noderings", "nr"
    );

    private CommandFilter() {}

    public static boolean isPrivate(String command) {
        String name = command.strip();
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        int space = name.indexOf(' ');
        if (space >= 0) {
            name = name.substring(0, space);
        }
        name = name.substring(name.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT);
        return PRIVATE.contains(name);
    }
}
