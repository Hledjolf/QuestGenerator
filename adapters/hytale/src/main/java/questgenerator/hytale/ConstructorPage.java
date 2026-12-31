package questgenerator.hytale;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.LinkedHashMap;
import java.util.Map;
import questgenerator.hytale.window.ConstructorWindow;
import questgenerator.hytale.window.UiOps;
import questgenerator.json.Json;

/**
 * The quest constructor as a raw {@code .ui} page (the Quest Log's pattern, which is Generous Operator's and
 * CommandDeck's). State and drawing live in {@link ConstructorWindow}; this class builds the page, decodes the
 * client's events and sends the redraws. Events run on the world's thread, where the quests live.
 */
final class ConstructorPage extends InteractiveCustomUIPage<ConstructorPage.NoEvent> {
    /** Events are decoded from the raw JSON, so the typed codec is never used. */
    static final class NoEvent {
        static final BuilderCodec<NoEvent> CODEC = BuilderCodec.builder(NoEvent.class, NoEvent::new).build();
    }

    private final ConstructorWindow window;
    private final Constructors owner;
    private final String player;
    private volatile boolean closed;

    ConstructorPage(PlayerRef player, ConstructorWindow window, Constructors owner) {
        super(player, CustomPageLifetime.CanDismiss, NoEvent.CODEC);
        this.window = window;
        this.owner = owner;
        this.player = player.getUuid().toString();
        owner.opened(this.player, this);
    }

    /** Whether the author closed it (the area glow starts: Constructors.glowTick). */
    boolean isClosed() {
        return closed;
    }

    /** Opens the constructor for a player, on the player's world thread. False if the player isn't in a world. */
    static boolean open(PlayerRef player, ConstructorWindow window, Constructors owner) {
        Ref<EntityStore> ref = player.getReference();
        if (ref == null || !ref.isValid()) return false;
        World world = ref.getStore().getExternalData().getWorld();
        Runnable r = () -> {
            Ref<EntityStore> now = player.getReference();
            if (now == null || !now.isValid()) return;
            Store<EntityStore> store = now.getStore();
            Player p = store.getComponent(now, Player.getComponentType());
            if (p != null) p.getPageManager().openCustomPage(now, store, new ConstructorPage(player, window, owner));
        };
        if (world.isInThread()) r.run();
        else world.execute(r);
        return true;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd, UIEventBuilder events, Store<EntityStore> store) {
        cmd.append(ConstructorWindow.DOC);
        // In another world the first draw is read on the windows thread and sent after: this thread mustn't wait.
        if (Elsewhere.onAnotherWorld()) {
            owner.plugin().onWindows(() -> {
                try {
                    send(owner.plugin().onWorldAndWait(window::open));
                } catch (RuntimeException e) {
                    owner.warn("The constructor failed to draw: " + e);
                }
            });
            return;
        }
        try {
            UiOps ops = owner.plugin().onWorldAndWait(window::open);
            UiTranslate.into(ops, cmd, events);
        } catch (RuntimeException e) {
            owner.warn("The constructor failed to draw: " + e);
        }
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, String rawData) {
        String action;
        Map<String, Object> data = new LinkedHashMap<>();
        try {
            if (!(Json.parse(rawData) instanceof Map<?, ?> m)) return;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String k = String.valueOf(e.getKey());
                data.put(k.startsWith("@") ? k.substring(1) : k, e.getValue());
            }
            Object a = data.remove("Action");
            action = a == null ? null : a.toString();
        } catch (RuntimeException bad) {
            owner.warn("An undecodable constructor event: " + rawData);
            return;
        }
        owner.plugin().questLog("constructor window: " + action + " " + data);
        owner.plugin().offWorld(() -> event(action, data));
    }

    private void event(String action, Map<String, Object> data) {
        try {
            UiOps ops = owner.plugin().onWorldAndWait(() -> window.onEvent(action, data));
            if (owner.closing(player)) {
                closed = true;
                Pages.close(playerRef, this);
                return;
            }
            send(ops);
        } catch (RuntimeException e) {
            owner.warn("The constructor failed on " + action + ": " + e);
        }
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        closed = true;
        super.onDismiss(ref, store);
    }

    private void send(UiOps ops) {
        Pages.send(playerRef, this, () -> closed, ops);
    }
}
