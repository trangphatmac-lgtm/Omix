package cn.omix.management;

import cn.omix.Client;
import cn.omix.util.IMinecraft;
import cn.omix.util.script.ScriptFiles;
import lombok.Getter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

public class FriendManager implements IMinecraft {
    @Getter
    private static final CopyOnWriteArrayList<String> friends = new CopyOnWriteArrayList<>();
    private final Path enemyFile = mc.runDirectory.toPath().resolve(Client.name).resolve("enemies.txt");
    @Getter
    private Set<String> enemies = Set.of();

    public FriendManager() {
        instance.getEventManager().register(this);
        if (Files.isRegularFile(enemyFile)) {
            try {
                var names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                names.addAll(Files.readAllLines(enemyFile));
                names.removeIf(String::isBlank);
                enemies = Collections.unmodifiableSet(names);
            } catch (IOException e) {
                Client.logger.warn("Could not load the enemy list", e);
            }
        }
    }

    public void addFriend(String name) {
        if (!friends.contains(name)) {
            friends.add(name);
        }
    }

    public void removeFriend(String name) {
        friends.remove(name);
    }

    public boolean isFriend(String name) {
        return friends.contains(name);
    }

    public boolean isEnemy(String name) {
        return enemies.contains(name);
    }

    public void setEnemies(Set<String> names) throws IOException {
        var updated = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        updated.addAll(names);
        ScriptFiles.atomicWrite(enemyFile, String.join("\n", updated));
        enemies = Collections.unmodifiableSet(updated);
    }
}
