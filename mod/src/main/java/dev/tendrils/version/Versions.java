package dev.tendrils.version;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The versions one side is running. "pack" is empty if it isn't known. */
public record Versions(String pack, String mod) {
    // Better Compatibility Checker has used both of these files, in TOML and JSON.
    private static final String[] CHECKER_FILES = {"config/bcc-common.toml", "config/bcc.json"};
    private static final Pattern PACK_VERSION =
            Pattern.compile("(?m)^[\\s{,]*\"?modpackVersion\"?\\s*[=:]\\s*\"([^\"]*)\"");

    /** Reads the pack version that Better Compatibility Checker shows. */
    public static String readPack(Path gameDir) {
        for (String name : CHECKER_FILES) {
            try {
                Path file = gameDir.resolve(name);
                if (!Files.exists(file)) continue;
                Matcher m = PACK_VERSION.matcher(Files.readString(file));
                if (m.find() && !m.group(1).isBlank()) return m.group(1).strip();
            } catch (IOException e) {
                // The same as not knowing. The server explains what to do.
            }
        }
        return "";
    }

    public String encode() {
        return mod + "|" + pack;
    }

    public static Versions decode(String text) {
        int bar = text.indexOf('|');
        return bar < 0 ? new Versions("", text) : new Versions(text.substring(bar + 1), text.substring(0, bar));
    }

    /**
     * Compares a player's versions with this server's.
     *
     * @param player null if the player doesn't have Tendrils at all
     * @return what to tell the player, or nothing if they may join
     */
    public Optional<String> refuse(Versions player) {
        boolean modOk = player != null && player.mod.equals(mod);
        boolean packOk = player != null && tidy(player.pack).equals(tidy(pack));
        if (modOk && packOk) return Optional.empty();

        StringBuilder s = new StringBuilder("Your versions don't match this server.\n\n");
        s.append("ATM10:  you have ").append(player == null || player.pack.isBlank() ? "an unknown version" : player.pack)
                .append(", the server has ").append(pack).append('\n');
        s.append("Tendrils:  you have ").append(player == null ? "none" : player.mod)
                .append(", the server has ").append(mod).append("\n\nHow to fix it:");
        if (!packOk && player != null) {
            s.append("\nInstall ATM10 ").append(pack).append(" in your launcher.");
            if (player.pack.isBlank()) {
                s.append("\nIf you already have it, turn Better Compatibility Checker back on.");
            }
        }
        if (!modOk) {
            s.append("\nAsk the server owner for tendrils.jar ").append(mod)
                    .append(", and put it in your mods folder").append(player == null ? "." : " instead of the old one.");
        }
        return Optional.of(s.append("\nThen restart Minecraft.").toString());
    }

    private static String tidy(String version) {
        return version.strip().replaceFirst("^[vV]", "");
    }
}
