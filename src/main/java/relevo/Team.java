package relevo;

import java.util.*;
import org.bukkit.ChatColor;
import org.bukkit.boss.BossBar;

class Team {
    final String name;
    ChatColor color = ChatColor.WHITE;
    final List<UUID> order = new ArrayList<>();
    final Set<UUID> bench = new HashSet<>();
    int period = 600;
    int left = 600;
    boolean blindness;
    boolean running;
    UUID current;
    BossBar bar;

    Team(String name) { this.name = name; }
}
