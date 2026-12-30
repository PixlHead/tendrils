package dev.tendrils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Who this server is, from the container's environment. Every server shares the same files,
 * so this can't live in a config file.
 */
public record Settings(Role role, String server, String packVersion, String dbUrl, String dbUser, String dbPassword) {
    public enum Role { HUB, HOME }

    public static final String HUB = "hub";

    public static class Invalid extends RuntimeException {
        public Invalid(String message) {
            super(message);
        }
    }

    public static Settings read(Map<String, String> env) {
        String server = required(env, "TENDRILS_SERVER");
        if (!server.matches("[a-z][a-z0-9-]*")) throw new Invalid("TENDRILS_SERVER '" + server + "' isn't a valid name");
        return new Settings(server.equals(HUB) ? Role.HUB : Role.HOME, server,
                required(env, "TENDRILS_PACK_VERSION"), required(env, "TENDRILS_DB_URL"),
                required(env, "TENDRILS_DB_USER"), password(env));
    }

    public boolean isHub() {
        return role == Role.HUB;
    }

    private static String password(Map<String, String> env) {
        String file = env.getOrDefault("TENDRILS_DB_PASSWORD_FILE", "");
        if (file.isBlank()) return required(env, "TENDRILS_DB_PASSWORD");
        try {
            return Files.readString(Path.of(file)).strip();
        } catch (IOException e) {
            throw new Invalid("can't read TENDRILS_DB_PASSWORD_FILE: " + e);
        }
    }

    private static String required(Map<String, String> env, String key) {
        String value = env.getOrDefault(key, "").strip();
        if (value.isEmpty()) {
            throw new Invalid(key + " is not set. A server with the Tendrils mod must know who it is, "
                    + "or it couldn't protect a player's home. Deploy with ./deploy.sh.");
        }
        return value;
    }

    /** Leaves the password out, so it can't end up in a log. */
    @Override
    public String toString() {
        return "Settings[" + role + " " + server + ", ATM10 " + packVersion + ", " + dbUrl + "]";
    }
}
