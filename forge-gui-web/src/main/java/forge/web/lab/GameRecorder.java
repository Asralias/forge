package forge.web.lab;

import com.google.common.eventbus.Subscribe;
import com.google.gson.GsonBuilder;
import forge.ai.pilot.GenericPilot;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameLogEntry;
import forge.game.card.Card;
import forge.game.event.GameEventGameFinished;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.localinstance.properties.ForgeConstants;
import forge.player.PlayerControllerHuman;
import forge.util.BuildInfo;
import forge.util.IHasForgeLog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Ours, not Forge's. Saves each game to one JSON file for the pilot training project. The file is rewritten at every turn, so a crash loses
 * at most the turn in progress. Players are named by seat, never by the name they play under. Nothing here may stop or slow a game, so
 * every failure is logged and swallowed.
 */
public final class GameRecorder implements IHasForgeLog {
    /** Any of Forge's own AI profiles. A seat set to the pilot says so, with the pilot's version. */
    private static final String STANDARD_AI = "standard";
    private static final int FORMAT = 1;
    private static volatile GameRecorder current;

    private final Game game;
    private final LocalDateTime started = LocalDateTime.now();
    private final Path file;
    /** Each player's real name and the seat name that replaces it, in turn order. */
    private final Map<Player, String> seats = new LinkedHashMap<>();
    private final Map<Player, Boolean> people = new LinkedHashMap<>();
    private final List<Map<String, Object>> notes = new ArrayList<>();
    private boolean finished;
    /** Set once the table is left with the game still running. Closing the table then ends the game as a draw, which is not its result. */
    private volatile boolean left;

    private GameRecorder(final Game game) {
        this.game = game;
        file = folder().resolve(started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".json");
        int n = 0;
        for (final Player p : game.getRegisteredPlayers()) {
            seats.put(p, "Seat " + ++n);
            people.put(p, p.getController() instanceof PlayerControllerHuman);
        }
    }

    /** The folder games are saved in: the forge.web.gamesDir property, or a games folder beside Forge's own files. */
    public static Path folder() {
        final String set = System.getProperty("forge.web.gamesDir", "").trim();
        return Path.of(set.isEmpty() ? ForgeConstants.ASSETS_DIR + "games" : set).toAbsolutePath().normalize();
    }

    /** Starts recording a game. Called when the table's own seat opens it. */
    public static void watch(final Game game) {
        final GameRecorder now = current;
        if (game == null || now != null && now.game == game) {
            return;
        }
        try {
            final GameRecorder fresh = new GameRecorder(game);
            game.subscribeToEvents(fresh);
            current = fresh;
        } catch (final RuntimeException e) {
            netLog.error(e, "This game will not be saved");
        }
    }

    /** Saves a game that is being left before it ended. */
    public static void leaving(final Game game) {
        final GameRecorder now = current;
        if (now != null && now.game == game) {
            now.left = true;
            now.save();
        }
    }

    /** Adds what the player says a computer player did wrong. Returns whether it was saved. */
    public static boolean badMove(final Game game, final String text) {
        final GameRecorder now = current;
        if (now == null || now.game != game || text == null || text.isBlank()) {
            return false;
        }
        now.note(text.trim());
        return now.save();
    }

    @Subscribe
    public void onTurn(final GameEventTurnBegan event) {
        // The seat may have been handed to the computer since the game opened, as when the player only watches
        for (final Player p : seats.keySet()) {
            if (!p.hasLost()) {
                people.put(p, p.getController() instanceof PlayerControllerHuman);
            }
        }
        save();
    }

    @Subscribe
    public void onFinished(final GameEventGameFinished event) {
        // Leaving a table also ends its game. That game was already saved as unfinished
        if (left) {
            return;
        }
        finished = game.getOutcome() != null;
        save();
    }

    private void note(final String text) {
        final Map<String, Object> n = new LinkedHashMap<>();
        n.put("text", hideNames(text));
        try {
            n.put("turn", game.getPhaseHandler().getTurn());
            n.put("activePlayer", seats.get(game.getPhaseHandler().getPlayerTurn()));
            n.put("phase", String.valueOf(game.getPhaseHandler().getPhase()));
            n.put("logLine", game.getGameLog().size());
            n.put("board", board());
        } catch (final RuntimeException e) {
            // The game goes on while this reads it, so the board can change underneath. The text and the turn matter most
            netLog.warn(e, "The board could not be read for a note");
        }
        synchronized (notes) {
            notes.add(n);
        }
    }

    private List<Map<String, Object>> board() {
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final Player p : seats.keySet()) {
            final Map<String, Object> one = new LinkedHashMap<>();
            one.put("seat", seats.get(p));
            one.put("life", p.getLife());
            one.put("cardsInHand", p.getCardsIn(ZoneType.Hand).size());
            final List<String> field = new ArrayList<>();
            for (final Card c : new ArrayList<>(p.getCardsIn(ZoneType.Battlefield))) {
                field.add(c.getName() + (c.isTapped() ? " (tapped)" : ""));
            }
            one.put("battlefield", field);
            out.add(one);
        }
        return out;
    }

    /** Longer names go first, so a name that is part of another cannot break it. Any capitals match, because Forge starts a sentence with one. */
    private String hideNames(final String text) {
        String out = text;
        final List<Player> byLength = new ArrayList<>(seats.keySet());
        byLength.sort((a, b) -> b.getName().length() - a.getName().length());
        for (final Player p : byLength) {
            if (!p.getName().isBlank()) {
                // Forge writes an extra or repeated phase as "AdditionalName's", with no space before the name
                out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])(Additional|Repeat)(?=" + Pattern.quote(p.getName()) + "(?![\\p{L}\\p{N}]))", "$1 ");
                out = out.replaceAll("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(p.getName()) + "(?![\\p{L}\\p{N}])", seats.get(p));
            }
        }
        return out;
    }

    private static List<String> cards(final CardPool pool) {
        final List<String> out = new ArrayList<>();
        if (pool != null) {
            for (final Map.Entry<PaperCard, Integer> e : pool) {
                out.add(e.getValue() + " " + e.getKey().getName());
            }
        }
        return out;
    }

    private Map<String, Object> describe() {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("format", FORMAT);
        out.put("started", started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        out.put("saved", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        out.put("forge", BuildInfo.getVersionString());
        out.put("status", finished ? "finished" : "unfinished");
        out.put("turns", game.getPhaseHandler().getTurn());
        String winner = null;
        final List<Map<String, Object>> players = new ArrayList<>();
        for (final Player p : seats.keySet()) {
            final Map<String, Object> one = new LinkedHashMap<>();
            final Deck deck = p.getRegisteredPlayer().getDeck();
            final boolean person = Boolean.TRUE.equals(people.get(p));
            one.put("seat", seats.get(p));
            one.put("player", person ? "person" : "computer");
            final Map<String, Object> pilot = person ? null : GenericPilot.report(p.getRegisteredPlayer().getPlayer());
            one.put("ai", person ? null : pilot == null ? STANDARD_AI : GenericPilot.PROFILE + " " + pilot.get("version"));
            one.put("pilot", pilot);
            one.put("deck", deck.getName());
            one.put("commander", cards(deck.get(DeckSection.Commander)).stream().map(c -> c.substring(c.indexOf(' ') + 1)).toList());
            one.put("life", p.getLife());
            // A player can be out of a pod long before it ends, so this is written as soon as it is known
            if (p.getOutcome() != null && (finished || p.getOutcome().lossState != GameLossReason.IntentionalDraw)) {
                one.put("won", p.getOutcome().hasWon());
                one.put("result", hideNames(String.valueOf(p.getOutcome())));
                if (p.getOutcome().hasWon()) {
                    winner = seats.get(p);
                }
            }
            one.put("lastTurn", p.getLastTurnNr());
            one.put("cards", cards(deck.getMain()));
            players.add(one);
        }
        out.put("winner", winner);
        out.put("players", players);
        synchronized (notes) {
            out.put("badMoves", new ArrayList<>(notes));
        }
        final List<String> log = new ArrayList<>();
        for (final GameLogEntry e : new ArrayList<>(game.getGameLog().getAllEntries())) {
            log.add(hideNames(e.toString()));
        }
        out.put("log", log);
        return out;
    }

    /** Written to a second file first, so a crash while writing cannot damage the last good save. */
    private synchronized boolean save() {
        try {
            Files.createDirectories(file.getParent());
            final Path part = file.resolveSibling(file.getFileName() + ".part");
            Files.writeString(part, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(describe()));
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (final IOException | RuntimeException e) {
            netLog.error(e, "Could not save this game to {}", file);
            return false;
        }
    }
}
