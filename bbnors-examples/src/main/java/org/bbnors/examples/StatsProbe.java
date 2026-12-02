package org.bbnors.examples;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

/**
 * Read-only check of the 2026-12-01 API additions in the live client: logs stats, boosts, poison,
 * the noted/stackable flags of inventory items and new chat lines every 3 seconds. Never clicks.
 *
 * <p>How to verify: drink a potion, take damage, toggle run, carry some notes and coins, and
 * compare the log with the skills tab, orbs and chatbox.
 */
@ScriptManifest(id = "stats-probe", name = "Stats probe", version = "1.0", author = "bbnors",
        category = Category.UTILITY,
        description = "Logs stats, boosts, poison, item flags and chat for in-game verification. Does not click.")
public final class StatsProbe implements Script {

    private long chatMark;

    @Override
    public void onStart(ScriptContext ctx) {
        chatMark = ctx.chat().mark();
        ctx.log().info("stats-probe started; " + ctx.chat().messages().size() + " chat lines already buffered");
    }

    @Override
    public int loop(ScriptContext ctx) {
        ctx.status("Probing");
        var s = ctx.stats();
        ctx.log().info(String.valueOf(s.snapshot()));
        ctx.log().info("HP " + s.hp() + "/" + s.maxHp() + " (" + s.hpPercent() + "%)  prayer " + s.prayer() + "/" + s.maxPrayer()
                + "  run " + s.runEnergy() + (s.runEnabled() ? " on" : " off") + (s.staminaActive() ? " +stamina" : "")
                + "  spec " + s.specialPercent() + "%  weight " + s.weight() + "kg  world " + s.world() + "  cb " + s.combatLevel());
        StringBuilder levels = new StringBuilder("levels:");
        for (Skill k : Skill.values()) {
            if (s.base(k) < 0) continue;
            levels.append(' ').append(k.displayName()).append('=').append(s.boosted(k)).append('/').append(s.base(k));
        }
        ctx.log().info(levels.toString());
        if (s.poisonedOrVenomed() || s.poisonImmune()) {
            ctx.log().info("poison: value=" + s.snapshot().poisonValue() + " poisoned=" + s.poisoned() + " venomed=" + s.venomed()
                    + " immune=" + s.poisonImmune() + " venomImmune=" + s.venomImmune() + " nextHit=" + s.snapshot().poisonDamage());
        }
        for (Item i : ctx.inventory().items()) {
            if (i.noted() || i.stackable()) {
                ctx.log().info("item slot " + i.slot() + ": " + i.name() + " x" + i.quantity()
                        + (i.noted() ? " [noted]" : "") + (i.stackable() ? " [stackable]" : "") + " id=" + i.id());
            }
        }
        for (ChatMessage m : ctx.chat().since(chatMark)) {
            ctx.log().info("chat #" + m.seq() + " t" + m.tick() + " " + m.type() + (m.sender().isEmpty() ? "" : " <" + m.sender() + ">") + ": " + m.text());
        }
        chatMark = ctx.chat().mark();
        return 3000;
    }
}
