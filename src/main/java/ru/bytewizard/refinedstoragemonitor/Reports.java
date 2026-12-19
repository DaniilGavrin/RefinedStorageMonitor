package ru.bytewizard.refinedstoragemonitor;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import java.nio.file.*;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

final class Reports {
    private static final AtomicBoolean busy = new AtomicBoolean();

    static void write(CommandSourceStack src, Snapshot snapshot, boolean display) {
        if (!busy.compareAndSet(false,true)) {
            src.sendFailure(Component.literal("Предыдущий экспорт ещё выполняется"));
            return;
        }
        Path path = FMLPaths.GAMEDIR.get().resolve(display ? "slint-displays/source/rsmonitor/network.slint"
                : "rsmonitor/network-"+snapshot.id()+"-"+System.currentTimeMillis()+".json");
        var server = src.getServer();
        Thread.ofVirtual().name("rs-monitor-export").start(() -> {
            try {
                Files.createDirectories(path.getParent());
                Path temp = Files.createTempFile(path.getParent(),"rsmonitor-", ".tmp");
                try {
                    Files.writeString(temp,display ? slint(snapshot) : RefinedStorageMonitor.JSON.toJson(snapshot));
                    Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(temp);
                }
                server.execute(() -> src.sendSuccess(() -> Component.literal("Снимок сохранён в "+path),false));
            } catch (Exception ex) {
                server.execute(() -> src.sendFailure(Component.literal("Сбой экспорта: "+ex.getMessage())));
            } finally {
                busy.set(false);
            }
        });
    }

    static String slint(Snapshot snapshot) {
        var s = snapshot.latest();
        return String.format(Locale.ROOT,"""
                export component NetworkPanel inherits Window {
                    width: 960px;
                    height: 240px;
                    background: #101923;
                    VerticalLayout {
                        padding: 22px;
                        Text { text: "RS  /  NETWORK %d     ·     %d NODES     ·     %.1f TPS"; font-size: 24px; color: #b7c8dc; }
                        Text { text: "IN   %.1f /s"; font-size: 48px; color: #59e4bd; }
                        Text { text: "OUT   %.1f /s"; font-size: 48px; color: #83b8ff; }
                    }
                }
                """,snapshot.id(),snapshot.nodes(),s.tps(),s.rate(s.in()),s.rate(s.out()));
    }
}
