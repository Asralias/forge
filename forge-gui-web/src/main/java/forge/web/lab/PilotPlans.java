package forge.web.lab;

import forge.ai.pilot.GenericPilot;
import forge.localinstance.properties.ForgeConstants;

import java.nio.file.Path;

/** Ours, not Forge's. Tells the pilot where its deck plans are. They describe private decks, so they are never part of this public code. */
public final class PilotPlans {
    private PilotPlans() {
    }

    /** The folder plans are read from: the forge.web.plansDir property, or a plans folder beside the player's decks. */
    public static Path folder() {
        final String set = System.getProperty("forge.web.plansDir", "").trim();
        return Path.of(set.isEmpty() ? ForgeConstants.USER_DIR + "plans" : set).toAbsolutePath().normalize();
    }

    public static void setUp() {
        GenericPilot.plansFrom(folder());
    }
}
