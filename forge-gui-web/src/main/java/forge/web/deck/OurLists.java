package forge.web.deck;

import forge.deck.DeckRecognizer;

/** Ours, not Forge's. Rewrites the parts of a pasted list that Forge misreads, keeping one line for each line so its marks still line up. */
final class OurLists {
    private OurLists() {
    }

    /**
     * Reads "// COMMANDER" as a heading, drops foil markers such as *F* and promo numbers such as 236s, and returns to the main deck at the blank line after a commander,
     * because sites that write the heading that way give the main deck none.
     */
    static String[] tidy(final String[] lines) {
        final String[] out = lines.clone();
        boolean commander = false;
        boolean read = false;
        for (int i = 0; i < out.length; i++) {
            final String line = out[i].trim();
            if (line.startsWith("//")) {
                final String heading = line.substring(2).trim();
                if (DeckRecognizer.isDeckSectionName(heading)) {
                    commander = heading.toLowerCase().startsWith("commander");
                    read = false;
                    out[i] = heading;
                }
            } else if (line.isEmpty()) {
                if (commander && read) {
                    out[i] = "Main";
                    commander = false;
                }
            } else {
                read = true;
                out[i] = out[i].replaceFirst("\\s*\\*[A-Za-z]{1,2}\\*\\s*$", "")
                        // Forge does not know promo printings such as (PLTR) 236s, so the card is read by its name alone
                        .replaceFirst("\\s*\\([A-Za-z0-9]{3,6}\\)\\s*\\d+[sp]\\s*$", "");
            }
        }
        return out;
    }
}
