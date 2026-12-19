package ru.bytewizard.refinedstoragemonitor;

import com.google.gson.Gson;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Mod(RefinedStorageMonitor.MODID)
public final class RefinedStorageMonitor {
    public static final String MODID = "refinedstoragemonitor";
    static final Gson JSON = new Gson();
    private static int liveDisplay;
    private static final Map<UUID,Integer> viewers = new HashMap<>();

    public RefinedStorageMonitor(IEventBus bus) {
        Monitor.init();
        bus.addListener(Wire::register);
        var events = NeoForge.EVENT_BUS;
        events.addListener((ServerAboutToStartEvent e) -> Monitor.boot(e.getServer()));
        events.addListener((ServerStoppedEvent e) -> {
            viewers.clear();
            liveDisplay=0;
            Monitor.shutdown();
        });
        events.addListener(RefinedStorageMonitor::tick);
        events.addListener(RefinedStorageMonitor::commands);
    }

    private static boolean allowed(CommandSourceStack src) {
        return src.hasPermission(2) || src.getServer().isSingleplayer()
                && src.getEntity() instanceof ServerPlayer p && src.getServer().isSingleplayerOwner(p.getGameProfile());
    }

    private static Wire.Frame frame(Snapshot snapshot, boolean open) {
        byte[] bytes = JSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > Wire.LIMIT) {
            snapshot = new Snapshot(snapshot.id(),List.of(snapshot.id()),snapshot.running(),snapshot.nodes(),
                    snapshot.used(),snapshot.capacity(),snapshot.history(),List.of(),List.of(),
                    List.of("Снимок слишком большой. Используй /rsmonitor export"),List.of(),
                    snapshot.power(),snapshot.emc(),snapshot.emcIssue());
            bytes = JSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
        }
        if (bytes.length > Wire.LIMIT) {
            var minimal = new Snapshot(snapshot.id(),snapshot.networks().subList(0,Math.min(1024,snapshot.networks().size())),
                    snapshot.running(),snapshot.nodes(),snapshot.used(),snapshot.capacity(),List.of(),List.of(),List.of(),
                    snapshot.alerts(),List.of(),null,null,"Снимок слишком большой · используй /rsmonitor export");
            bytes = JSON.toJson(minimal).getBytes(StandardCharsets.UTF_8);
        }
        return new Wire.Frame(open,bytes,new byte[0]);
    }

    static void select(ServerPlayer p, int id) {
        if (id < 0 || !allowed(p.createCommandSourceStack())) viewers.remove(p.getUUID());
        else viewers.replace(p.getUUID(),id);
    }

    private static void tick(ServerTickEvent.Post e) {
        Monitor.tick();
        if (liveDisplay!=0 && e.getServer().getTickCount()%600==0) {
            Snapshot snap=Monitor.snapshot(liveDisplay);
            if (snap.id()==liveDisplay) Reports.write(e.getServer().createCommandSourceStack(),snap,true);
            else liveDisplay=0;
        }
        if (viewers.isEmpty() || e.getServer().getTickCount()%20 != 0) return;
        Map<Integer,Wire.Frame> cache = new HashMap<>();
        viewers.entrySet().removeIf(entry -> {
            var p = e.getServer().getPlayerList().getPlayer(entry.getKey());
            if (p == null || !allowed(p.createCommandSourceStack())) return true;
            var frame = cache.computeIfAbsent(entry.getValue(),id -> frame(Monitor.snapshot(id),false));
            PacketDistributor.sendToPlayer(p,frame.forViewer(p));
            return false;
        });
    }

    private static int reply(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.literal(text),false);
        return 1;
    }

    private static void commands(RegisterCommandsEvent event) {
        var root = Commands.literal("rsmonitor").requires(RefinedStorageMonitor::allowed)
                .executes(ctx -> {
                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                    Snapshot s = Monitor.snapshot(0);
                    viewers.put(p.getUUID(),s.id());
                    PacketDistributor.sendToPlayer(p,frame(s,true).forViewer(p));
                    return 1;
                });
        for (String action : List.of("start","stop","reset","status","export","display")) {
            var command = Commands.literal(action).executes(ctx -> run(ctx.getSource(),action,0));
            if (Set.of("status","export","display").contains(action)) {
                command.then(Commands.argument("id",IntegerArgumentType.integer(1))
                        .executes(ctx -> run(ctx.getSource(),action,IntegerArgumentType.getInteger(ctx,"id"))));
            }
            root.then(command);
        }
        root.then(Commands.literal("live")
                .then(Commands.literal("off").executes(ctx -> {
                    liveDisplay=0;
                    return reply(ctx.getSource(),"Обновление SlintDisplay выключено");
                }))
                .then(Commands.argument("id",IntegerArgumentType.integer(1)).executes(ctx -> {
                    int id=IntegerArgumentType.getInteger(ctx,"id");
                    var snap=Monitor.snapshot(id);
                    if (snap.id()!=id) return reply(ctx.getSource(),"Сеть недоступна");
                    liveDisplay=id;
                    Reports.write(ctx.getSource(),snap,true);
                    return reply(ctx.getSource(),"SlintDisplay · сеть #"+id+" · каждые 600 тиков");
                })));
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack src, String action, int id) {
        switch (action) {
            case "reset" -> { Monitor.reset(); return reply(src,"Статистика всех сетей сброшена"); }
            case "start","stop" -> {
                boolean on = action.equals("start");
                Monitor.enable(on);
                return reply(src,on ? "Сбор метрик включён" : "Сбор метрик приостановлен");
            }
        }
        var snap = Monitor.snapshot(id);
        if (id != 0 && snap.id()!=id) {
            src.sendFailure(Component.literal("Сеть #"+id+" недоступна"));
            return 0;
        }
        if (action.equals("status")) {
            var s = snap.latest();
            return reply(src,String.format(Locale.ROOT,
                    "RS #%d · %s · узлов %d · вход %.1f/с · выход %.1f/с · %.1f TPS · сети %s",
                    snap.id(),snap.running()?"сбор":"пауза",snap.nodes(),s.rate(s.in()),s.rate(s.out()),s.tps(),snap.networks()));
        }
        Reports.write(src,snap,action.equals("display"));
        return 1;
    }
}
