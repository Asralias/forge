package forge.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.event.GameEventGameFinished;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.gamemodes.match.HostedMatch;
import forge.gamemodes.match.LobbySlot;
import forge.gamemodes.match.LobbySlotType;
import forge.gui.GuiBase;
import forge.web.lab.GameRecorder;
import forge.web.match.NetplaySeat;
import forge.web.match.WebGuiGame;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Ours, not Forge's. What a saved game says, read back from the file. */
public class GameRecorderTest {
    private Path folder;

    @BeforeClass
    public void setUp() {
        WebTestSupport.initModel();
    }

    @BeforeMethod
    public void newFolder() throws IOException {
        folder = Files.createTempDirectory("recorded");
        System.setProperty("forge.web.gamesDir", folder.toString());
    }

    @AfterMethod(alwaysRun = true)
    public void defaultFolder() {
        System.clearProperty("forge.web.gamesDir");
    }

    private JsonObject saved() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            final List<Path> all = files.filter(f -> f.toString().endsWith(".json")).toList();
            Assert.assertEquals(all.size(), 1, "saved games");
            return JsonParser.parseString(Files.readString(all.get(0))).getAsJsonObject();
        }
    }

    private static JsonObject seat(final JsonObject game, final boolean person) {
        for (final var e : game.getAsJsonArray("players")) {
            if (e.getAsJsonObject().get("player").getAsString().equals(person ? "person" : "computer")) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("no such seat");
    }

    interface Body {
        void run(NetplaySeat local, Game game, TestBrowser browser) throws Exception;
    }

    /** One person and the given number of computers. */
    private static void play(final int computers, final Deck web, final boolean answers, final Body body) throws Exception {
        play(Collections.nCopies(computers, TestDecks.of("Bears", "Grizzly Bears", 20, "Forest", 20)), "Default", web, answers, body);
    }

    /** One person, and a computer with the given AI profile for each of the given decks. */
    static void play(final List<Deck> theirs, final String profile, final Deck web, final boolean answers, final Body body) throws Exception {
        final int computers = theirs.size();
        final NetplaySeat local = new NetplaySeat();
        final WebGuiGame gui = new WebGuiGame(PlayerSettings.saved());
        final TestBrowser browser = new TestBrowser(gui, answers);
        gui.attach(browser);
        try {
            GuiBase.getInterface().invokeInEdtAndWait(() -> {
                local.openHost("Web Player", gui, () -> { }, (from, text) -> { });
                while (local.hostedLobby().getNumberOfSlots() < computers + 1) {
                    local.hostedLobby().addSlot();
                }
                final Iterator<Deck> next = theirs.iterator();
                for (int i = 0; i < computers + 1; i++) {
                    final LobbySlot slot = local.hostedLobby().getSlot(i);
                    if (i != local.webSeat()) {
                        slot.setType(LobbySlotType.AI);
                        slot.setName("Computer " + i);
                        slot.setAiProfile(profile);
                    }
                    slot.setDeck(i == local.webSeat() ? web : next.next());
                    slot.setIsReady(true);
                }
                local.prepare().run();
            });
            WebHubTest.awaitTrue(() -> {
                final HostedMatch match = local.hostedMatch();
                return match != null && match.getGame() != null && local.recordedGame() == match.getGame();
            }, "the game was not recorded");
            body.run(local, local.recordedGame(), browser);
        } finally {
            GuiBase.getInterface().invokeInEdtAndWait(local::shutdown);
            browser.stop();
        }
    }

    // Fails if leaving a pod after being knocked out loses that result, or gives one to the seats still playing
    @Test(timeOut = 120000)
    public void leavingAPodKeepsTheResultOfASeatThatIsOut() throws Exception {
        play(3, TestDecks.of("Islands", "Island", 40), false, (local, game, browser) -> {
            for (final Player p : game.getRegisteredPlayers()) {
                if (WebTestSupport.isWebSeat(p)) {
                    Assert.assertTrue(p.loseConditionMet(GameLossReason.LifeReachedZero, null));
                }
            }
            GuiBase.getInterface().invokeInEdtAndWait(local::shutdown);
            WebHubTest.awaitTrue(game::isGameOver, "the game did not end");
            Assert.assertTrue(GameRecorder.badMove(game, "Web Player: a late note in AdditionalWeb Player's combat. WEB player loses 3 life."));
        });
        final JsonObject game = saved();
        Assert.assertEquals(game.get("status").getAsString(), "unfinished");
        Assert.assertFalse(game.has("winner"));
        Assert.assertFalse(seat(game, true).get("won").getAsBoolean());
        Assert.assertTrue(seat(game, true).has("result"));
        int computers = 0;
        for (final var e : game.getAsJsonArray("players")) {
            final JsonObject one = e.getAsJsonObject();
            if (one.get("player").getAsString().equals("computer")) {
                computers++;
                Assert.assertFalse(one.has("won"), "a seat still playing has a result");
            }
        }
        Assert.assertEquals(computers, 3);
        Assert.assertFalse(game.toString().toLowerCase(Locale.ROOT).contains("web player"), "the player's name was saved");
    }

    // Fails if a game played to its end is not saved as finished, with a winner
    @Test(timeOut = 360000)
    public void aFinishedGameHasAWinner() throws Exception {
        // The web seat loses by drawing from an empty library a few turns in
        play(1, TestDecks.of("Islands", "Island", 8), true, (local, game, browser) -> {
            Assert.assertTrue(browser.gameOver.await(300, TimeUnit.SECONDS), "game did not finish");
            WebHubTest.awaitTrue(() -> {
                try {
                    return saved().get("status").getAsString().equals("finished");
                } catch (final IOException e) {
                    return false;
                }
            }, "the finished game was not saved");
        });
        final JsonObject game = saved();
        Assert.assertEquals(game.get("winner").getAsString(), seat(game, false).get("seat").getAsString());
        Assert.assertTrue(seat(game, false).get("won").getAsBoolean());
        Assert.assertFalse(seat(game, true).get("won").getAsBoolean());
        Assert.assertEquals(seat(game, false).get("ai").getAsString(), "standard");
        final JsonArray log = game.getAsJsonArray("log");
        Assert.assertFalse(log.isEmpty());
        Assert.assertFalse(game.toString().toLowerCase(Locale.ROOT).contains("web player"), "the player's name was saved");
    }

    // Fails if a game that really ends as a draw is taken for one that was left
    @Test(timeOut = 120000)
    public void aRealDrawIsFinishedWithNoWinner() throws Exception {
        play(1, TestDecks.of("Islands", "Island", 40), false, (local, game, browser) -> {
            game.setGameOver(GameEndReason.Draw);
            // The match fires this when a game ends. Closing the table then changes nothing
            game.fireEvent(new GameEventGameFinished());
        });
        final JsonObject game = saved();
        Assert.assertEquals(game.get("status").getAsString(), "finished");
        Assert.assertFalse(game.has("winner"));
        for (final var e : game.getAsJsonArray("players")) {
            Assert.assertFalse(e.getAsJsonObject().get("won").getAsBoolean());
        }
    }
}
