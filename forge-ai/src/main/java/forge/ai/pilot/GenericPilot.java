package forge.ai.pilot;

import com.google.common.collect.MapMaker;
import forge.LobbyPlayer;
import forge.util.AITimeoutTracker;
import forge.ai.AiCardMemory;
import forge.ai.AiController;
import forge.ai.ComputerUtilMana;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.GameEntity;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostSacrifice;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * One pilot for any deck. It knows kinds of rule, never card or deck names: those come from plans/DECK.json.
 * It steers only the seats set to it, each with the plan that fits its own deck, and only in the real game (not in the engine's
 * look-ahead copies). It does nothing at all without a plan, or in the test kit with -Dplans=off.
 *
 * Kinds of rule: castFirst, hold, sacrificeFirst, protect, keepManaFor, attack, modes. PLAN-FORMAT.md explains them.
 */
public final class GenericPilot {
    private GenericPilot() { }

    /** The old single-deck pilots stay off unless a test asks for them with PILOT_OLD=on in the environment. */
    public static final boolean OLD = "on".equals(System.getenv("PILOT_OLD"));
    private static final boolean LOG = System.getenv("PILOT_LOG") != null;

    /** The AI profile that gives a computer seat this pilot. Every other profile plays exactly as it did before. */
    public static final String PROFILE = "My pilot";
    /** Written in saved games. Raise it when the pilot plays differently. */
    public static final String VERSION = "2";
    /** A plan is used when the deck still holds this share of the cards the plan names, so a few swapped cards don't lose it. */
    private static final double ENOUGH = 0.8;

    /** What the pilot knows about one seat. The look-ahead's copies of a game share the seat's lobby player, so they share this too. */
    private static final class Seat {
        private volatile String planName = null;
        private volatile Map<String, Object> plan = null;
        private volatile String trouble = null;
        private final Set<String> notes = Collections.synchronizedSet(new LinkedHashSet<>());
    }

    private static final Map<LobbyPlayer, Seat> SEATS = new MapMaker().weakKeys().makeMap();
    private static volatile Path folder = null;
    /** The test kit steers one named player with one plan. The app leaves these empty. */
    private static volatile String hero = null;
    private static volatile Seat heroSeat = null;

    /** Called once by the test kit's game runner. */
    public static void load(final String home, final String deck) {
        hero = deck;
        heroSeat = new Seat();
        if ("off".equals(System.getProperty("plans"))) { return; }
        final Path f = Path.of(home, "plans", deck + ".json");
        if (!Files.exists(f)) { System.err.println("PLAN none for " + deck); return; }
        try {
            heroSeat.plan = map(new Json(Files.readString(f)).read());
            heroSeat.planName = deck;
            System.err.println("PLAN loaded " + f);
        } catch (final Exception e) {
            throw new RuntimeException("Bad plan " + f + ": " + e.getMessage(), e);
        }
    }

    /** Called once by the app: the folder of plan files. Each seat picks the one that fits its deck when its game starts. */
    public static void plansFrom(final Path plans) { folder = plans; }

    /** The pilot's seat for this player, or null when the standard AI plays it. */
    private static Seat seat(final Player p) {
        if (p == null) { return null; }
        if (hero != null) { return p.getName().equals(hero) ? heroSeat : null; }
        final LobbyPlayer who = p.getRegisteredPlayer().getPlayer(); // the seat's own, also while somebody else controls its turn
        if (!(who instanceof LobbyPlayerAi) || !PROFILE.equals(((LobbyPlayerAi) who).getAiProfile())) { return null; }
        return SEATS.computeIfAbsent(who, k -> choosePlan(p.getRegisteredPlayer().getDeck()));
    }

    /** The name of the plan the pilot would follow with this deck, or null when none fits. The app shows it before a game. */
    public static String planFor(final Deck deck) { return choosePlan(deck).planName; }

    private static Seat choosePlan(final Deck cards) {
        final Seat seat = new Seat();
        double best = 0;
        try {
            final Set<String> deck = new HashSet<>();
            for (final Map.Entry<DeckSection, CardPool> section : cards) {
                for (final Map.Entry<PaperCard, Integer> c : section.getValue()) { deck.add(c.getKey().getName()); }
            }
            final List<Path> files = new ArrayList<>();
            if (folder != null && Files.isDirectory(folder)) {
                try (DirectoryStream<Path> found = Files.newDirectoryStream(folder, "*.json")) { found.forEach(files::add); }
            }
            files.sort(Comparator.comparing(Path::toString));
            for (final Path f : files) {
                try {
                    final Map<String, Object> plan = map(new Json(Files.readString(f)).read());
                    final double fit = fit(plan, deck);
                    if (fit >= ENOUGH && fit > best) {
                        best = fit;
                        seat.plan = plan;
                        seat.planName = f.getFileName().toString().replaceFirst("\\.json$", "");
                    }
                } catch (final IOException | RuntimeException e) {
                    System.err.println("My pilot can't read " + f + ": " + e);
                }
            }
        } catch (final IOException | RuntimeException e) {
            System.err.println("My pilot can't look for a plan: " + e);
        }
        if (seat.plan == null) { seat.trouble = "no plan fits this deck, so the standard AI played it"; }
        return seat;
    }

    /** The share of the cards a plan has rules for that are in the deck. Groups such as "creature" don't count. */
    private static double fit(final Map<String, Object> plan, final Set<String> deck) {
        final Set<String> named = new HashSet<>();
        for (final String kind : List.of("castFirst", "hold", "keepManaFor", "modes")) {
            for (final Object o : list(plan.get(kind))) { named.add(str(map(o), "card")); }
        }
        for (final Object o : list(map(plan.get("attack")).get("stayHome"))) { named.add(str(map(o), "card")); }
        named.removeAll(GROUPS);
        if (named.isEmpty()) { return 0; }
        int found = 0;
        for (final String n : named) { if (deck.contains(n)) { found++; } }
        return (double) found / named.size();
    }

    private static final Set<String> GROUPS = Set.of("commander", "creature", "land", "spare land", "creature token", "token", "ninjutsu");

    private static boolean active(final Player p) {
        final Seat seat = seat(p);
        return seat != null && seat.plan != null && !p.getGame().isSimulationCopy();
    }

    private static Map<String, Object> plan(final Player p) {
        final Seat seat = seat(p);
        return seat == null || seat.plan == null ? Map.of() : seat.plan;
    }

    /**
     * Runs one of the pilot's decisions. In the app a fault switches the pilot off for this seat, and the standard AI plays on.
     * The test kit stops instead, because there a hidden fault would spoil the results.
     */
    private static <T> T decide(final Player me, final T standard, final Supplier<T> pilot) {
        try {
            return pilot.get();
        } catch (final AITimeoutTracker.Expired e) {
            throw e; // the engine's own way of stopping a long think
        } catch (final RuntimeException e) {
            final Seat seat = seat(me);
            if (hero != null || seat == null) { throw e; }
            seat.plan = null;
            seat.trouble = "stopped on turn " + me.getGame().getPhaseHandler().getTurn() + ", and the standard AI played on: " + e;
            System.err.println("My pilot " + seat.trouble);
            e.printStackTrace();
            return standard;
        }
    }

    /** What to write in a saved game about this seat, or null when it was set to a standard AI. Kept after the game ends. */
    public static Map<String, Object> report(final LobbyPlayer who) {
        if (!(who instanceof LobbyPlayerAi) || !PROFILE.equals(((LobbyPlayerAi) who).getAiProfile())) { return null; }
        final Map<String, Object> out = new LinkedHashMap<>();
        final Seat seat = SEATS.get(who);
        out.put("version", VERSION);
        if (seat != null) {
            out.put("plan", seat.planName);
            out.put("trouble", seat.trouble);
            synchronized (seat.notes) { out.put("rulesUsed", new ArrayList<>(seat.notes)); }
        }
        return out;
    }

    /** Remembers when a rule was used, once a turn. With PILOT_LOG set it is also printed each time, so a dead rule is easy to spot. */
    private static void note(final Player p, final String s) {
        final Seat seat = seat(p);
        final String line = p.getGame().getPhaseHandler().getTurn() + " " + s;
        if (hero == null && seat != null) { seat.notes.add(line); }
        if (LOG) { System.err.println("RULE " + line); }
    }

    // ---- castFirst -----------------------------------------------------------------------------------------------

    /** Called before the engine picks a play. Returns an ability to use now, or null to leave it to the engine. */
    public static SpellAbility playFirst(final Player me) {
        return decide(me, null, () -> playFirstNow(me));
    }

    private static SpellAbility playFirstNow(final Player me) {
        if (!active(me) || !me.getGame().getStack().isEmpty()) { return null; }
        final PhaseHandler ph = me.getGame().getPhaseHandler();
        if (!ph.isPlayerTurn(me)) { return null; }
        final SpellAbility kill = castLifePump(me);
        if (kill != null) { note(me, "kill " + kill.getHostCard().getName()); return kill; }
        if (ph.is(PhaseType.MAIN2)) { release(me); }
        if (!ph.is(PhaseType.MAIN1) && !ph.is(PhaseType.MAIN2)) { return null; }
        for (final Map<String, Object> r : rules(me, "castFirst")) {
            if (!"force".equals(r.get("how"))) { continue; }
            final SpellAbility x = castable(me, str(r, "card"));
            if (x != null && !x.usesTargeting() && conditions(me, r)) { note(me, "force " + x.getHostCard().getName()); return x; }
        }
        if (ph.is(PhaseType.MAIN1)) { reserve(me); }
        return null;
    }

    /** The engine's shortlist, with the plan's favourites moved to the front. Look-ahead still has the last word. */
    public static List<SpellAbility> order(final Player me, final List<SpellAbility> approved) {
        return decide(me, approved, () -> orderNow(me, approved));
    }

    private static List<SpellAbility> orderNow(final Player me, final List<SpellAbility> approved) {
        if (!active(me) || approved.size() < 2) { return approved; }
        for (final Map<String, Object> r : rules(me, "castFirst")) {
            if ("allow".equals(r.get("how"))) { continue; }
            for (final SpellAbility x : approved) {
                if (!x.isSpell() || x.getHostCard() == null || !is(x.getHostCard(), str(r, "card")) || !conditions(me, r)) { continue; }
                if (x == approved.get(0)) { return approved; }
                final List<SpellAbility> out = new ArrayList<>(approved);
                out.remove(x);
                out.add(0, x);
                note(me, "prefer " + x.getHostCard().getName());
                return out;
            }
        }
        return approved;
    }

    private static SpellAbility castable(final Player me, final String name) {
        final AiController ai = ((PlayerControllerAi) me.getController()).getAi();
        for (final Card c : me.getCardsIn(List.of(ZoneType.Command, ZoneType.Hand))) {
            if (!is(c, name)) { continue; }
            for (final SpellAbility x : c.getAllPossibleAbilities(me, true)) {
                if (!x.isSpell() || x.costHasManaX()) { continue; }
                x.setActivatingPlayer(me);
                if (!ai.hasFailedToCast(x) && x.canPlay() && ComputerUtilMana.canPayManaCost(x, me, 0, false)) { return x; }
            }
        }
        return null;
    }

    /** The plan wants this card cast, so its drawbacks when it arrives are no reason to keep it back. Used in look-ahead copies too. */
    public static boolean worthCasting(final Player me, final Card card) {
        return decide(me, false, () -> worthCastingNow(me, card));
    }

    private static boolean worthCastingNow(final Player me, final Card card) {
        for (final Map<String, Object> r : rules(me, "castFirst")) { if (is(card, str(r, "card"))) { return true; } }
        return false;
    }

    // ---- hold ----------------------------------------------------------------------------------------------------

    /** True: the plan says not to use this card yet. Its conditions say when it may be used. */
    public static boolean held(final Player me, final SpellAbility sa) {
        return decide(me, false, () -> heldNow(me, sa));
    }

    private static boolean heldNow(final Player me, final SpellAbility sa) {
        if (!active(me) || !sa.isSpell() || sa.getHostCard() == null) { return false; }
        for (final Map<String, Object> r : rules(me, "hold")) {
            if (!matches(me, sa.getHostCard(), str(r, "card"))) { continue; }
            if (!anyOf(me, r.get("until"), sa, null)) { note(me, "hold " + sa.getHostCard().getName()); return true; }
        }
        return false;
    }

    // ---- conditions ----------------------------------------------------------------------------------------------

    /** One set of conditions, or a list of sets of which one is enough. An empty set is never true. */
    private static boolean anyOf(final Player me, final Object until, final SpellAbility paying, final Card attacker) {
        for (final Object o : until instanceof List ? list(until) : List.of(map(until))) {
            if (!map(o).isEmpty() && conditions(me, map(o), paying, attacker)) { return true; }
        }
        return false;
    }

    /** Every condition named in the rule must be true. Unknown ones are an error, so a typo can't pass as a rule. */
    private static boolean conditions(final Player me, final Map<String, Object> r) { return conditions(me, r, null, null); }

    /** paying: the spell a hold rule is about. attacker: the creature a stayHome rule is about. Null in every other rule. */
    private static boolean conditions(final Player me, final Map<String, Object> r, final SpellAbility paying, final Card attacker) {
        final PhaseHandler ph = me.getGame().getPhaseHandler();
        for (final Map.Entry<String, Object> e : r.entrySet()) {
            final Object v = e.getValue();
            boolean ok;
            switch (e.getKey()) {
                case "card": case "how": case "why": case "until": case "choose": case "otherwise": case "ifAttackerCanBeBlocked": ok = true; break;
                case "phase": ok = "main1".equals(v) ? ph.is(PhaseType.MAIN1, me) : ph.is(PhaseType.MAIN2, me); break;
                case "inPlay": ok = inPlay(me, (String) v); break;
                case "inPlayAny": ok = false;
                    for (final Object o : list(v)) { for (final Card c : me.getCardsIn(ZoneType.Battlefield)) { ok |= matches(me, c, (String) o); } }
                    break;
                case "spare": ok = spare(me, list(v), paying); break;
                case "attackCouldKill": ok = attackCouldKill(me, attacker) == "yes".equals(v); break;
                case "notInPlay": ok = !inPlay(me, (String) v); break;
                case "myCreaturesAtLeast": ok = me.getCreaturesInPlay().size() >= num(v); break;
                case "myCreaturesAtMost": ok = me.getCreaturesInPlay().size() <= num(v); break;
                case "manaAtLeast": ok = ComputerUtilMana.getAvailableManaEstimate(me) >= num(v); break;
                case "manaSourcesAtMost": ok = manaSources(me) <= num(v); break;
                case "turn": ok = "mine".equals(v) == ph.isPlayerTurn(me); break;
                case "newCreaturesAtMost": ok = newCreatures(me) <= num(v); break;
                case "theirCreaturesAtLeast": ok = false; for (final Player o : foes(me)) { ok |= o.getCreaturesInPlay().size() >= num(v); } break;
                case "handAtLeast": ok = me.getCardsIn(ZoneType.Hand).size() >= num(v); break;
                case "myLifeAtMost": ok = me.getLife() <= num(v); break;
                case "theirLifeAtMost": ok = false; for (final Player o : foes(me)) { ok |= o.getLife() <= num(v); } break;
                case "theirPowerLeadAtLeast": ok = strongest(me) - power(me) >= num(v); break;
                case "theirAttackAtLeast": ok = attacking(me) >= num(v); break;
                case "opponentsAtMost": ok = foes(me).size() <= num(v); break;
                case "opponentsAtLeast": ok = foes(me).size() >= num(v); break;
                default: throw new IllegalArgumentException("The plan uses an unknown condition: " + e.getKey());
            }
            if (!ok) { return false; }
        }
        return true;
    }

    /** We can give up one of these cards or groups: it isn't protected, and paying for the spell doesn't use it up, as it can a Treasure. */
    private static boolean spare(final Player me, final List<Object> what, final SpellAbility paying) {
        final List<Card> spare = new ArrayList<>();
        for (final Card c : me.getCardsIn(ZoneType.Battlefield)) {
            for (final Object o : what) { if (!isProtected(me, c) && matches(me, c, (String) o)) { spare.add(c); break; } }
        }
        if (spare.isEmpty() || paying == null) { return !spare.isEmpty(); }
        paying.setActivatingPlayer(me);
        final CardCollection used = ComputerUtilMana.getManaSourcesToPayCost(
                ComputerUtilMana.calculateManaCost(paying.getPayCosts(), paying, me, true, 0, false), paying, me, false);
        if (used == null) { return true; } // it can't be paid for, so it won't be cast anyway
        for (final Card c : spare) { if (!used.contains(c) || !usedUp(c)) { return true; } }
        return false;
    }

    /** Making mana with this card costs us the card. */
    private static boolean usedUp(final Card c) {
        for (final SpellAbility m : c.getManaAbilities()) { if (m.getPayCosts() == null || !m.getPayCosts().hasSpecificCostType(CostSacrifice.class)) { return false; } }
        return true;
    }

    /** What attacks the same player as this creature is enough to kill them if unblocked, without the card we'd have to give up. */
    private static boolean attackCouldKill(final Player me, final Card attacker) {
        if (attacker == null) { throw new IllegalArgumentException("attackCouldKill only works in a stayHome rule"); }
        final Combat combat = me.getGame().getCombat();
        final GameEntity target = combat == null ? null : combat.getDefenderByAttacker(attacker);
        if (!(target instanceof Player)) { return false; }
        final CardCollection others = new CardCollection(me.getCardsIn(ZoneType.Battlefield));
        others.remove(attacker);
        final List<Card> lost = giveUp(me, others, 1);
        int damage = 0;
        for (final Card c : combat.getAttackersOf(target)) { if (lost == null || !lost.contains(c)) { damage += Math.max(0, c.getNetCombatDamage()); } }
        return damage >= ((Player) target).getLife();
    }

    /** How many creatures arrived on our side this turn, not counting the commander. */
    private static int newCreatures(final Player me) {
        int n = 0;
        for (final Card c : me.getCreaturesInPlay()) { if (!c.isCommander() && c.getTurnInZone() == me.getGame().getPhaseHandler().getTurn()) { n++; } }
        return n;
    }

    private static List<Player> foes(final Player me) {
        final List<Player> out = new ArrayList<>();
        for (final Player o : me.getOpponents()) { if (!o.hasLost()) { out.add(o); } }
        return out;
    }

    private static int power(final Player p) {
        int t = 0;
        for (final Card c : p.getCreaturesInPlay()) { t += Math.max(0, c.getNetPower()); }
        return t;
    }

    private static int strongest(final Player me) {
        int t = 0;
        for (final Player o : foes(me)) { t = Math.max(t, power(o)); }
        return t;
    }

    private static int attacking(final Player me) {
        final Combat combat = me.getGame().getCombat();
        int t = 0;
        if (combat != null && !me.getGame().getPhaseHandler().isPlayerTurn(me)) {
            for (final Card c : combat.getAttackersOf(me)) { t += Math.max(0, c.getNetCombatDamage()); }
        }
        return t;
    }

    private static int manaSources(final Player me) {
        int n = 0;
        for (final Card c : me.getCardsIn(ZoneType.Battlefield)) { if (!c.getManaAbilities().isEmpty()) { n++; } }
        return n;
    }

    private static boolean inPlay(final Player me, final String name) {
        for (final Card c : me.getCardsIn(ZoneType.Battlefield)) { if (is(c, name)) { return true; } }
        return false;
    }

    // ---- sacrificeFirst and protect --------------------------------------------------------------------------------

    /** What to give up, best choice first, or null to leave it to the engine. */
    public static CardCollection sacrifice(final Player me, final CardCollectionView options, final int amount) {
        return decide(me, null, () -> sacrificeNow(me, options, amount));
    }

    private static CardCollection sacrificeNow(final Player me, final CardCollectionView options, final int amount) {
        if (!active(me)) { return null; }
        final CardCollection out = giveUp(me, options, amount);
        if (out != null) { note(me, "sacrifice " + out); }
        return out;
    }

    private static CardCollection giveUp(final Player me, final CardCollectionView options, final int amount) {
        if (amount < 1 || !plan(me).containsKey("sacrificeFirst")) { return null; }
        final List<Card> pick = new ArrayList<>();
        for (final Object o : list(plan(me).get("sacrificeFirst"))) {
            for (final Card c : options) { if (!pick.contains(c) && !isProtected(me, c) && matches(me, c, (String) o)) { pick.add(c); } }
        }
        // nothing on the list is left, so something real has to go
        final List<Card> rest = new ArrayList<>();
        for (final Card c : options) { if (!pick.contains(c)) { rest.add(c); } }
        rest.sort(Comparator.comparingInt((Card c) -> forcedLoss(me, c)).thenComparingInt(c -> c.isToken() ? 0 : 1).thenComparingInt(Card::getCMC));
        pick.addAll(rest);
        if (pick.size() < amount) { return null; }
        return new CardCollection(pick.subList(0, amount));
    }

    /** Cheap cards first, then a land we can spare, then expensive cards, then lands we need, then protected cards. */
    private static int forcedLoss(final Player me, final Card c) {
        if (c.isLand()) { return manaSources(me) >= 8 ? 1 : 3; }
        return isProtected(me, c) ? 4 : c.isToken() || c.getCMC() <= 3 ? 0 : 2;
    }

    private static boolean isProtected(final Player me, final Card c) {
        for (final Object o : list(plan(me).get("protect"))) { if (matches(me, c, (String) o)) { return true; } }
        return false;
    }

    /** A card name, or one of the groups: commander, land, spare land, creature token, token. A token's own name works too. */
    private static boolean matches(final Player me, final Card c, final String what) {
        switch (what) {
            case "commander": return c.isCommander() && c.getOwner() == me;
            case "creature": return c.isCreature() && !c.isCommander();
            case "land": return c.isLand();
            case "spare land": return c.isLand() && c.isBasicLand() && manaSources(me) >= 7;
            case "creature token": return c.isToken() && c.isCreature() && c.getNetPower() <= 2;
            case "token": return c.isToken();
            default: return is(c, what);
        }
    }

    /** Names are compared without "Token", so "Treasure" finds a Treasure Token. */
    private static boolean is(final Card c, final String name) {
        final String n = c.getName();
        return n.equals(name) || c.isToken() && n.equals(name + " Token");
    }

    /** Creatures that may go back to hand for a ninja, cheapest first. Empty: leave it to the engine. */
    public static List<Card> ninjutsuCarriers(final Player me) {
        return decide(me, List.of(), () -> ninjutsuCarriersNow(me));
    }

    private static List<Card> ninjutsuCarriersNow(final Player me) {
        final List<Card> out = new ArrayList<>();
        final Combat combat = me.getGame().getCombat();
        if (!active(me) || combat == null || !plan(me).containsKey("protect")) { return out; }
        for (final Card c : combat.getUnblockedAttackers()) {
            if (c.getController() == me && !c.isToken() && !isProtected(me, c)) { out.add(c); }
        }
        out.sort(Comparator.comparingInt((Card c) -> c.isEquipped() ? 1 : 0).thenComparingInt(Card::getCMC));
        return out;
    }

    // ---- keepManaFor -----------------------------------------------------------------------------------------------

    /** Before combat: put lands aside for something that is used after blocks. "ninjutsu" means any ninja in hand. */
    private static void reserve(final Player me) {
        if (!plan(me).containsKey("keepManaFor")) { return; }
        release(me);
        for (final Map<String, Object> r : rules(me, "keepManaFor")) {
            if (!conditions(me, r)) { continue; }
            final boolean ninja = "ninjutsu".equals(str(r, "card"));
            if (ninja && !someoneGetsThrough(me)) { continue; }
            SpellAbility best = null;
            for (final Card c : me.getCardsIn(ZoneType.Hand)) {
                if (!ninja && !is(c, str(r, "card"))) { continue; }
                for (final SpellAbility x : c.getSpellAbilities()) {
                    if (ninja ? !x.isNinjutsu() : !x.isSpell()) { continue; }
                    x.setActivatingPlayer(me);
                    if (ComputerUtilMana.canPayManaCost(x, me, 0, false) && (best == null || c.getCMC() > best.getHostCard().getCMC())) { best = x; }
                }
            }
            if (best == null) { continue; }
            note(me, "keep mana for " + best.getHostCard().getName());
            ((PlayerControllerAi) me.getController()).getAi().reserveManaSources(best, PhaseType.COMBAT_DECLARE_BLOCKERS, false);
            return;
        }
    }

    private static void release(final Player me) {
        AiCardMemory.clearMemorySet(me, AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_DECLBLK);
    }

    /** One of our creatures, not a protected one, can attack somebody who can't block it. */
    private static boolean someoneGetsThrough(final Player me) {
        final boolean lone = onePerOpponent(me);
        for (final Player o : foes(me)) {
            for (final Card c : me.getCreaturesInPlay()) {
                if (c.isToken() || isProtected(me, c) || !CombatUtil.canAttack(c, o)) { continue; }
                boolean blockable = false;
                for (final Card b : o.getCreaturesInPlay()) { if (CombatUtil.canBlock(c, b)) { blockable = true; } }
                if (!blockable || lone) { return true; }
            }
        }
        return false;
    }

    // ---- attack ----------------------------------------------------------------------------------------------------

    private static boolean onePerOpponent(final Player me) {
        final Map<String, Object> a = map(plan(me).get("attack"));
        return "onePerOpponent".equals(a.get("style")) && (!a.containsKey("while") || inPlay(me, str(a, "while")));
    }

    /** attack.style onePerOpponent: send one creature at each opponent while the named card is in play. */
    public static void adjustAttack(final Player me, final Combat combat) {
        if (!active(me)) { return; }
        final Map<Card, GameEntity> before = new LinkedHashMap<>();
        for (final Card c : CardLists.filterControlledBy(combat.getAttackers(), me)) { before.put(c, combat.getDefenderByAttacker(c)); }
        final boolean done = decide(me, false, () -> { adjustAttackNow(me, combat); return true; });
        if (!done) { // put the standard AI's attack back as it was
            for (final Card c : new ArrayList<>(CardLists.filterControlledBy(combat.getAttackers(), me))) { combat.removeFromCombat(c); }
            before.forEach(combat::addAttacker);
        }
    }

    private static void adjustAttackNow(final Player me, final Combat combat) {
        if (!active(me)) { return; }
        for (final Object o : list(map(plan(me).get("attack")).get("stayHome"))) {
            for (final Card c : new ArrayList<>(CardLists.filterControlledBy(combat.getAttackers(), me))) {
                if (matches(me, c, str(map(o), "card")) && !anyOf(me, map(o).get("until"), null, c)) { combat.removeFromCombat(c); note(me, "stay home " + c.getName()); }
            }
        }
        if (!onePerOpponent(me)) { return; }
        final List<Player> foes = foes(me);
        // against a single opponent a wide attack may already be the better plan
        if (foes.size() < 2 && combat.getAttackers().size() > 2) { return; }
        final List<Object> first = list(map(plan(me).get("attack")).get("sendFirst"));
        final List<Card> pool = new ArrayList<>();
        for (final Card c : me.getCreaturesInPlay()) {
            for (final Player o : foes) { if (CombatUtil.canAttack(c, o)) { pool.add(c); break; } }
        }
        pool.sort(Comparator.comparingInt((Card c) -> rank(c, first)).thenComparingInt(c -> -c.getNetCombatDamage()));
        final boolean threat = "biggestThreat".equals(map(plan(me).get("attack")).get("target"));
        // the plan's best attacker goes at whoever is strongest on the board, or by default at whoever has fewest blockers
        foes.sort(threat ? Comparator.comparingInt((Player o) -> -power(o)).thenComparingInt(o -> -o.getLife())
                : Comparator.comparingInt((Player o) -> o.getCreaturesInPlay().size()));
        final int max = strongest(me) >= me.getLife() ? 1 : foes.size(); // keep blockers home when the swing back could kill
        for (final Card own : new ArrayList<>(CardLists.filterControlledBy(combat.getAttackers(), me))) { combat.removeFromCombat(own); }
        int k = 0;
        for (final Card c : pool) {
            if (k >= max) { break; }
            for (final Player o : foes) {
                if (combat.getAttackersOf(o).isEmpty() && CombatUtil.canAttack(c, o)) { combat.addAttacker(c, o); k++; break; }
            }
        }
        note(me, "one attacker each: " + k);
    }

    private static int rank(final Card c, final List<Object> first) {
        for (int i = 0; i < first.size(); i++) { if (is(c, (String) first.get(i))) { return i; } }
        return first.size();
    }

    // ---- modes -----------------------------------------------------------------------------------------------------

    /** For a "choose one" ability of a card in the plan: the mode whose text contains the plan's words, or null. */
    public static AbilitySub chooseMode(final Player me, final SpellAbility sa, final List<AbilitySub> choices) {
        return decide(me, null, () -> chooseModeNow(me, sa, choices));
    }

    private static AbilitySub chooseModeNow(final Player me, final SpellAbility sa, final List<AbilitySub> choices) {
        if (!active(me)) { return null; }
        for (final Map<String, Object> r : rules(me, "modes")) {
            if (sa.getHostCard() == null || !is(sa.getHostCard(), str(r, "card")) || !conditions(me, r)) { continue; }
            for (final Object want : list("yes".equals(r.get("ifAttackerCanBeBlocked")) && !blockable(me, sa) ? r.get("otherwise") : r.get("choose"))) {
                for (final AbilitySub c : choices) {
                    if (c.getParamOrDefault("SpellDescription", "").contains((String) want)) { note(me, "mode " + want); return c; }
                }
            }
        }
        return null;
    }

    private static boolean blockable(final Player me, final SpellAbility sa) {
        final Object at = sa.getTriggeringObject(AbilityKey.Attackers);
        Card atk = at instanceof Card ? (Card) at : null;
        if (at instanceof Iterable) { for (final Object x : (Iterable<?>) at) { if (x instanceof Card) { atk = (Card) x; } } }
        final Combat combat = me.getGame().getCombat();
        if (atk == null || combat == null || atk.hasDoubleStrike()) { return true; }
        final Player d = combat.getDefenderPlayerByAttacker(atk);
        if (d != null) { for (final Card b : d.getCreaturesInPlay()) { if (CombatUtil.canBlock(atk, b)) { return true; } } }
        return false;
    }

    // ---- a held life-for-power spell is cast on the turn it kills ----------------------------------------------------

    /** A held spell that gives +X power for X life: cast on an unblocked attacker for exactly enough to kill, or not at all. */
    private static SpellAbility castLifePump(final Player me) {
        final PhaseHandler ph = me.getGame().getPhaseHandler();
        final Combat combat = ph.getCombat();
        if (combat == null || !ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS, me)) { return null; }
        SpellAbility x = null;
        for (final Map<String, Object> r : rules(me, "hold")) {
            for (final Card c : me.getCardsIn(ZoneType.Hand)) {
                if (!is(c, str(r, "card"))) { continue; }
                for (final SpellAbility s : c.getSpellAbilities()) {
                    final CostPayLife life = s.getPayCosts() == null ? null : s.getPayCosts().getCostPartByType(CostPayLife.class);
                    if (s.isSpell() && s.getApi() == ApiType.Pump && s.usesTargeting() && life != null && "X".equals(life.getAmount())) { x = s; }
                }
            }
        }
        if (x == null) { return null; }
        x.setActivatingPlayer(me);
        release(me);
        if (!x.canPlay() || !ComputerUtilMana.canPayManaCost(x, me, 0, false)) { return null; }
        Card best = null;
        int price = 99;
        for (final Card c : combat.getUnblockedAttackers()) {
            final Player o = combat.getDefenderPlayerByAttacker(c);
            if (c.getController() != me || o == null || combat.getDefenderByAttacker(c) != o || !x.canTarget(c)) { continue; }
            int others = 0;
            for (final Card d : combat.getUnblockedAttackers()) {
                if (d != c && combat.getDefenderByAttacker(d) == o) { others += d.getNetCombatDamage() * (d.hasDoubleStrike() ? 2 : 1); }
            }
            final int hits = c.hasDoubleStrike() ? 2 : 1;
            int p = (o.getLife() - others + hits - 1) / hits - c.getNetCombatDamage();
            if (c.isCommander()) { p = Math.min(p, (21 - o.getCommanderDamage(c) + hits - 1) / hits - c.getNetCombatDamage()); }
            if (p <= 0) { return null; } // already dead without it
            final int spare = foes(me).size() < 2 ? 1 : Math.max(8, strongest(me) + 1); // keep enough to live through the others
            if (p < price && me.canPayLife(p, false, null) && me.getLife() - p >= spare) { price = p; best = c; }
        }
        if (best == null) { return null; }
        x.resetTargets();
        x.getTargets().add(best);
        x.setXManaCostPaid(price);
        return x;
    }

    // ---- reading the plan --------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(final Object o) { return o == null ? Map.of() : (Map<String, Object>) o; }

    @SuppressWarnings("unchecked")
    private static List<Object> list(final Object o) { return o == null ? List.of() : (List<Object>) o; }

    private static List<Map<String, Object>> rules(final Player me, final String kind) {
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final Object o : list(plan(me).get(kind))) { out.add(map(o)); }
        return out;
    }

    private static String str(final Map<String, Object> r, final String k) { return String.valueOf(r.get(k)); }

    private static int num(final Object o) { return ((Double) o).intValue(); }

    /** Just enough JSON: objects, lists, strings, numbers. */
    private static final class Json {
        private final String s;
        private int i = 0;
        Json(final String s) { this.s = s; }

        private char peek() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) { i++; }
            if (i >= s.length()) { throw new IllegalArgumentException("ends too early"); }
            return s.charAt(i);
        }

        private void eat(final char c) {
            if (peek() != c) { throw new IllegalArgumentException("expected " + c + " at character " + i); }
            i++;
        }

        Object read() {
            final char c = peek();
            if (c == '{') {
                final Map<String, Object> m = new LinkedHashMap<>();
                eat('{');
                while (peek() != '}') {
                    final String k = text();
                    eat(':');
                    m.put(k, read());
                    if (peek() == ',') { i++; }
                }
                i++;
                return m;
            }
            if (c == '[') {
                final List<Object> l = new ArrayList<>();
                eat('[');
                while (peek() != ']') { l.add(read()); if (peek() == ',') { i++; } }
                i++;
                return l;
            }
            if (c == '"') { return text(); }
            final int from = i;
            while (i < s.length() && "+-.0123456789eE".indexOf(s.charAt(i)) >= 0) { i++; }
            return Double.valueOf(s.substring(from, i));
        }

        private String text() {
            eat('"');
            final StringBuilder b = new StringBuilder();
            while (s.charAt(i) != '"') {
                if (s.charAt(i) == '\\') {
                    i++;
                    if (s.charAt(i) == 'u') { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 5; continue; }
                }
                b.append(s.charAt(i++));
            }
            i++;
            return b.toString();
        }
    }
}
