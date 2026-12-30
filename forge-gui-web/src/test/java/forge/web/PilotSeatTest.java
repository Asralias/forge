package forge.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import forge.ai.AiProfileUtil;
import forge.ai.pilot.GenericPilot;
import forge.deck.Deck;
import forge.localinstance.properties.ForgeConstants;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Ours, not Forge's. Computer seats set to the pilot, each with the plan for its own deck. */
public class PilotSeatTest {
    private Path games;

    @BeforeClass
    public void setUp() throws IOException {
        WebTestSupport.initModel();
        final Path plans = Files.createTempDirectory("plans");
        Files.writeString(plans.resolve("BearPlan.json"), "{\"castFirst\": [{\"card\": \"Grizzly Bears\", \"how\": \"force\", \"phase\": \"main1\"}]}");
        Files.writeString(plans.resolve("GoblinPlan.json"), "{\"castFirst\": [{\"card\": \"Raging Goblin\", \"how\": \"force\", \"phase\": \"main1\"}]}");
        // A condition the pilot doesn't know stops it the first time the rule is looked at
        Files.writeString(plans.resolve("FaultyPlan.json"), "{\"hold\": [{\"card\": \"Hill Giant\", \"until\": {\"noSuchCondition\": 1}}]}");
        Files.writeString(plans.resolve("NotJson.json"), "this is not a plan");
        GenericPilot.plansFrom(plans);
        games = Files.createTempDirectory("piloted");
        System.setProperty("forge.web.gamesDir", games.toString());
    }

    @AfterClass(alwaysRun = true)
    public void tearDown() {
        System.clearProperty("forge.web.gamesDir");
        GenericPilot.plansFrom(null);
    }

    // Fails if seats share a plan, a deck without one or a faulty plan stops the game, or the saved game doesn't say which happened
    @Test(timeOut = 360000)
    public void everySeatFollowsItsOwnPlan() throws Exception {
        final List<Deck> theirs = List.of(TestDecks.of("Any name", "Grizzly Bears", 20, "Forest", 20), TestDecks.of("Goblins", "Raging Goblin", 20, "Mountain", 20),
                TestDecks.of("Giants", "Hill Giant", 20, "Mountain", 20), TestDecks.of("Unplanned", "Scryb Sprites", 20, "Forest", 20));
        // The web seat does nothing. The game goes on long enough for every seat to have cast something
        GameRecorderTest.play(theirs, GenericPilot.PROFILE, TestDecks.of("Islands", "Island", 14), true, (local, game, browser) ->
                WebHubTest.awaitTrue(() -> game.isGameOver() || game.getPhaseHandler().getTurn() > 30, "the game stopped"));
        final Map<String, JsonObject> seats = new HashMap<>();
        try (Stream<Path> files = Files.list(games)) {
            final JsonObject game = JsonParser.parseString(Files.readString(files.findFirst().orElseThrow())).getAsJsonObject();
            game.getAsJsonArray("players").forEach(p -> seats.put(p.getAsJsonObject().get("deck").getAsString(), p.getAsJsonObject()));
        }
        Assert.assertFalse(seats.get("Islands").has("pilot"));
        for (final Deck d : theirs) {
            Assert.assertEquals(seats.get(d.getName()).get("ai").getAsString(), "My pilot " + GenericPilot.VERSION);
        }
        final JsonObject bears = seats.get("Any name").getAsJsonObject("pilot");
        Assert.assertEquals(bears.get("plan").getAsString(), "BearPlan");
        Assert.assertFalse(bears.has("trouble"));
        Assert.assertTrue(bears.getAsJsonArray("rulesUsed").toString().contains("force Grizzly Bears"), bears.toString());
        final JsonObject goblins = seats.get("Goblins").getAsJsonObject("pilot");
        Assert.assertEquals(goblins.get("plan").getAsString(), "GoblinPlan");
        Assert.assertTrue(goblins.getAsJsonArray("rulesUsed").toString().contains("force Raging Goblin"), goblins.toString());
        Assert.assertTrue(seats.get("Giants").getAsJsonObject("pilot").get("trouble").getAsString().startsWith("stopped on turn"));
        final JsonObject none = seats.get("Unplanned").getAsJsonObject("pilot");
        Assert.assertFalse(none.has("plan"));
        Assert.assertTrue(none.get("trouble").getAsString().startsWith("no plan"));
    }

    // Fails if the pilot's profile differs from Default, so that only its plans change how it plays, or a random profile can pick it
    @Test
    public void thePilotStartsFromTheDefaultProfile() throws IOException {
        final Path profiles = Path.of(ForgeConstants.AI_PROFILE_DIR);
        Assert.assertEquals(Files.readString(profiles.resolve(GenericPilot.PROFILE + ".ai")), Files.readString(profiles.resolve("Default.ai")));
        for (int i = 0; i < 200; i++) {
            Assert.assertNotEquals(AiProfileUtil.getRandomProfile(), GenericPilot.PROFILE);
        }
    }
}
