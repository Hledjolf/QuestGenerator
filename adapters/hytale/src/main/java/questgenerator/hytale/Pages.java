package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPage;
import com.hypixel.hytale.protocol.packets.interface_.Page;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import questgenerator.hytale.window.UiOps;

/**
 * Updates to a window that's open, and closing it. The game's own {@code sendUpdate} sends later, without looking at
 * which page is open by then; the client applies an update to whatever page it has, and disconnects on an element that
 * page doesn't have. Here the look and the sending are one step on the player's world thread.
 */
final class Pages {
    private Pages() {}

    /** Sends a redraw, if the page is still the player's open one. */
    static void send(PlayerRef player, CustomUIPage page, BooleanSupplier closed, UiOps ops) {
        if (ops == null || ops.isEmpty()) return;
        whileOpen(player, page, closed, pages -> {
            UICommandBuilder cmd = new UICommandBuilder();
            UIEventBuilder ev = new UIEventBuilder();
            UiTranslate.into(ops, cmd, ev);
            pages.updateLegacyCustomPage(new CustomPage(page.getClass().getName(), false, false, page.getLifetime(), cmd.getCommands(), ev.getEvents()));
        });
    }

    /** Closes the page, if it's still the player's open one: never another that has opened since. */
    static void close(PlayerRef player, CustomUIPage page) {
        whileOpen(player, page, () -> false, pages -> {
            Ref<EntityStore> ref = player.getReference();
            pages.setPage(ref, ref.getStore(), Page.None);
        });
    }

    private static void whileOpen(PlayerRef player, CustomUIPage page, BooleanSupplier closed, Consumer<PageManager> then) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return;
        World world = ref.getStore().getExternalData().getWorld();
        Runnable r = () -> {
            Ref<EntityStore> now = player.getReference();
            if (closed.getAsBoolean() || now == null || !now.isValid()) return;
            Store<EntityStore> store = now.getStore();
            // They may have gone to another world since: its thread isn't this one.
            if (store.getExternalData().getWorld() != world) return;
            Player p = store.getComponent(now, Player.getComponentType());
            if (p != null && p.getPageManager().getCustomPage() == page) then.accept(p.getPageManager());
        };
        if (world.isInThread()) r.run();
        else world.execute(r);
    }
}
