package org.l2start.bots.brain.basic;

import java.util.Locale;

/**
 * Defense allied-bot party commands. Case-insensitive <em>exact</em> match only so normal chat does not trigger them.
 */
public final class DefenseCommands {
    public enum Command {
        NONE, FOLLOW, COME, HOLD, ASSIST, AUTO, BUFF, HELP
    }

    /**
     * Party-chat help line (Russian keys + English aliases).
     * Must stay ≤100 chars — {@code MobiusActuators.sayParty} rejects longer text.
     */
    public static final String HELP_TEXT =
        "команды: за мной, ко мне, стой, атака, свободно, баф, помощь (follow/come/hold/assist/auto/buff)";

    private DefenseCommands() {
    }

    /** Exact match after trim + lower case + ё→е. Unknown / empty / long chat → {@link Command#NONE}. */
    public static Command parse(String raw) {
        if (raw == null) {
            return Command.NONE;
        }
        final String t = raw.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
        if (t.isEmpty() || (t.length() > 40)) {
            return Command.NONE;
        }
        return switch (t) {
            case "за мной", "follow" -> Command.FOLLOW;
            case "ко мне", "come" -> Command.COME;
            case "стой", "hold" -> Command.HOLD;
            case "атака", "assist" -> Command.ASSIST;
            case "свободно", "auto" -> Command.AUTO;
            case "баф", "buff" -> Command.BUFF;
            case "помощь", "help" -> Command.HELP;
            default -> Command.NONE;
        };
    }
}
