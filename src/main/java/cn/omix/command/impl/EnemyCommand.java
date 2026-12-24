package cn.omix.command.impl;

import cn.omix.Client;
import cn.omix.command.Command;
import cn.omix.util.Util;

import java.io.IOException;
import java.util.TreeSet;

public final class EnemyCommand extends Command {
    public EnemyCommand() {
        super(".enemy [name ... | -]", "enemy", "e");
    }

    @Override
    public void execute(String[] arguments) {
        var manager = Client.instance.getFriendManager();
        if (arguments.length > 1) {
            var names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            names.addAll(manager.getEnemies());
            if (arguments[1].equals("-")) {
                names.clear();
            } else {
                for (int i = 1; i < arguments.length; i++) {
                    String name = arguments[i];
                    if (!names.remove(name)) names.add(name);
                }
            }
            try {
                manager.setEnemies(names);
            } catch (IOException e) {
                Util.logToChat("&cFailed to save the enemy list.");
                return;
            }
        }
        Util.logToChat("Enemies (" + manager.getEnemies().size() + ") &b" + String.join(", ", manager.getEnemies()));
    }
}
