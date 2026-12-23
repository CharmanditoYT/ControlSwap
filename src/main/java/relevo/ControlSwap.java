package relevo;

import java.io.File;
import java.io.IOException;
import java.util.*;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.advancement.Advancement;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public class ControlSwap extends JavaPlugin implements Listener {
    private final Map<String, Team> teams = new LinkedHashMap<>();
    private YamlConfiguration data;
    private File file;
    private int ticks;

    /** Menu propio: orden de turnos (team != null) o vista de inventario. */
    private static class Menu implements InventoryHolder {
        final Team team;
        int selected = -1;
        Inventory inv;
        Menu(Team team) { this.team = team; }
        @Override public Inventory getInventory() { return inv; }
    }

    @Override
    public void onEnable() {
        getDataFolder().mkdirs();
        file = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(file);
        load();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
    }

    @Override
    public void onDisable() {
        save();
        for (Team t : teams.values()) if (t.bar != null) t.bar.removeAll();
    }

    // ---------- datos ----------

    private void load() {
        ConfigurationSection all = data.getConfigurationSection("teams");
        if (all == null) return;
        for (String name : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(name);
            Team t = new Team(name);
            t.color = ChatColor.valueOf(s.getString("color", "WHITE"));
            for (String id : s.getStringList("order")) t.order.add(UUID.fromString(id));
            for (String id : s.getStringList("bench")) t.bench.add(UUID.fromString(id));
            t.period = s.getInt("period", 600);
            t.left = s.getInt("left", t.period);
            t.blindness = s.getBoolean("blindness");
            t.running = s.getBoolean("running");
            String current = s.getString("current");
            if (current != null) t.current = UUID.fromString(current);
            teams.put(name, t);
        }
    }

    private void save() {
        data.set("teams", null);
        for (Team t : teams.values()) {
            String p = "teams." + t.name + ".";
            data.set(p + "color", t.color.name());
            data.set(p + "order", strings(t.order));
            data.set(p + "bench", strings(t.bench));
            data.set(p + "period", t.period);
            data.set(p + "left", t.left);
            data.set(p + "blindness", t.blindness);
            data.set(p + "running", t.running);
            data.set(p + "current", t.current == null ? null : t.current.toString());
        }
        try { data.save(file); } catch (IOException e) { getLogger().severe("No se pudo guardar: " + e); }
    }

    private static List<String> strings(Collection<UUID> ids) {
        List<String> out = new ArrayList<>();
        for (UUID id : ids) out.add(id.toString());
        return out;
    }

    /** Guarda lo que tenia un jugador antes de entrar a esperar. */
    private void backup(Player p) {
        String k = "backup." + p.getUniqueId();
        if (data.contains(k)) return;
        data.set(k + ".inv", Arrays.asList(p.getInventory().getContents()));
        data.set(k + ".mode", p.getGameMode().name());
        save();
    }

    private void restore(Player p) {
        String k = "backup." + p.getUniqueId();
        if (!data.contains(k)) return;
        List<?> list = data.getList(k + ".inv");
        p.setSpectatorTarget(null);
        p.getInventory().setContents(list.toArray(new ItemStack[0]));
        p.setGameMode(GameMode.valueOf(data.getString(k + ".mode")));
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        data.set(k, null);
        save();
    }

    // ---------- turnos ----------

    private Team teamOf(UUID id) {
        for (Team t : teams.values()) if (t.order.contains(id)) return t;
        return null;
    }

    private boolean isWaiting(Player p) {
        Team t = teamOf(p.getUniqueId());
        return t != null && t.running && !p.getUniqueId().equals(t.current);
    }

    private Player next(Team t) {
        int start = t.order.indexOf(t.current);
        for (int i = 1; i <= t.order.size(); i++) {
            UUID id = t.order.get((start + i) % t.order.size());
            Player p = Bukkit.getPlayer(id);
            if (p != null && !id.equals(t.current) && !t.bench.contains(id)) return p;
        }
        return null;
    }

    private void makeWaiting(Player p) {
        p.closeInventory();
        p.getInventory().clear();
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setGameMode(GameMode.SPECTATOR);
    }

    private boolean rotate(Team t) {
        Player from = Bukkit.getPlayer(t.current);
        Player to = next(t);
        if (from == null || to == null || from.isDead() || to.isDead()) return false;
        t.current = to.getUniqueId(); // antes de mover: los eventos ya ven al nuevo dueño
        Body.move(from, to);
        makeWaiting(from);
        t.left = t.period;
        to.sendTitle(ChatColor.GREEN + "¡Tu turno!", "", 0, 30, 10);
        save();
        return true;
    }

    private void start(Team t, CommandSender who) {
        if (t.running) { who.sendMessage("Ya está en marcha."); return; }
        List<Player> ready = new ArrayList<>();
        for (UUID id : t.order) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !p.isDead() && !t.bench.contains(id)) ready.add(p);
        }
        if (ready.size() < 2) { who.sendMessage("Se necesitan 2 jugadores disponibles."); return; }
        Player first = ready.get(0);
        t.current = first.getUniqueId();
        t.running = true;
        t.left = t.period;
        if (first.getGameMode() == GameMode.SPECTATOR) first.setGameMode(GameMode.SURVIVAL);
        for (UUID id : t.order) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.equals(first)) continue;
            backup(p);
            makeWaiting(p);
        }
        save();
        who.sendMessage("Equipo " + t.name + " iniciado.");
    }

    private void stop(Team t) {
        t.running = false;
        data.set("backup." + t.current, null); // el cuerpo se queda con quien lo tiene
        if (t.bar != null) t.bar.removeAll();
        for (UUID id : t.order) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue; // se restaura cuando entre
            if (!id.equals(t.current)) {
                Player holder = Bukkit.getPlayer(t.current);
                if (holder != null) { p.setSpectatorTarget(null); p.teleport(holder); }
                restore(p);
            }
        }
        save();
    }

    private void tick() {
        ticks++;
        for (Team t : teams.values()) {
            if (!t.running) continue;
            Player holder = Bukkit.getPlayer(t.current);
            boolean active = holder != null && !holder.isDead();
            Player next = next(t);
            if (active && next != null) {
                if (--t.left <= 0) {
                    if (rotate(t)) { holder = Bukkit.getPlayer(t.current); next = next(t); }
                    else t.left = 20;
                } else if (t.left <= 100 && t.left % 20 == 0) {
                    holder.playSound(holder.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.RECORDS, 1f, 1f);
                    next.playSound(next.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.RECORDS, 1f, 1.5f);
                }
            }
            if (ticks % 5 == 0) refresh(t, holder, next);
        }
        if (ticks % 600 == 0) save();
    }

    private void refresh(Team t, Player holder, Player next) {
        if (t.bar == null) t.bar = Bukkit.createBossBar("", barColor(t.color), BarStyle.SOLID);
        String title = t.color + t.name + ChatColor.WHITE + " | Juega: " + name(t.current)
                + " | Sigue: " + (next == null ? "-" : next.getName()) + " | " + (t.left + 19) / 20 + "s";
        t.bar.setTitle(holder == null ? title + " (pausa)" : title);
        t.bar.setProgress(Math.max(0, Math.min(1, t.left / (double) t.period)));

        for (UUID id : t.order) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            t.bar.addPlayer(p);
            if (id.equals(t.current) || holder == null) continue;
            if (p.getGameMode() != GameMode.SPECTATOR) p.setGameMode(GameMode.SPECTATOR);
            if (t.blindness) p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, false, false));
            else p.removePotionEffect(PotionEffectType.BLINDNESS);
            if (!holder.isDead() && (!p.getWorld().equals(holder.getWorld()) || !holder.equals(p.getSpectatorTarget()))) {
                attach(p, holder);
            }
            ItemStack hand = holder.getInventory().getItemInMainHand();
            String info = "Mano: " + hand.getType().name().toLowerCase() + " x" + hand.getAmount()
                    + " | Vida: " + (int) Math.ceil(holder.getHealth()) + " | Comida: " + holder.getFoodLevel()
                    + " | /cs inv";
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(info));
        }
    }

    private void attach(Player p, Player holder) {
        p.setSpectatorTarget(null);
        p.teleport(holder);
        getServer().getScheduler().runTaskLater(this, () -> {
            if (isWaiting(p) && p.isOnline() && holder.isOnline() && p.getWorld().equals(holder.getWorld())) {
                p.setSpectatorTarget(holder);
            }
        }, 2L);
    }

    private static BarColor barColor(ChatColor c) {
        switch (c) {
            case RED: case DARK_RED: return BarColor.RED;
            case BLUE: case DARK_BLUE: case AQUA: case DARK_AQUA: return BarColor.BLUE;
            case GREEN: case DARK_GREEN: return BarColor.GREEN;
            case YELLOW: case GOLD: return BarColor.YELLOW;
            case LIGHT_PURPLE: return BarColor.PINK;
            case DARK_PURPLE: return BarColor.PURPLE;
            default: return BarColor.WHITE;
        }
    }

    private static String name(UUID id) {
        String n = id == null ? null : Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "-" : n;
    }

    // ---------- eventos ----------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Team t = teamOf(p.getUniqueId());
        if (isWaiting(p)) { backup(p); makeWaiting(p); }
        else if (t == null || !t.running) restore(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Team t = teamOf(p.getUniqueId());
        if (t == null) return;
        if (t.bar != null) t.bar.removePlayer(p);
        if (t.running && p.getUniqueId().equals(t.current) && rotate(t)) p.setGameMode(GameMode.SPECTATOR);
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE && isWaiting(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent e) {
        Team t = teamOf(e.getPlayer().getUniqueId());
        if (t == null || !t.running || !e.getPlayer().getUniqueId().equals(t.current)) return;
        Advancement a = e.getAdvancement();
        for (UUID id : t.order) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || id.equals(t.current)) continue;
            for (String c : a.getCriteria()) p.getAdvancementProgress(a).awardCriteria(c);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Menu)) return;
        e.setCancelled(true);
        Menu m = (Menu) h;
        int slot = e.getRawSlot();
        if (m.team == null || slot < 0 || slot >= m.team.order.size()) return;
        if (m.selected < 0) {
            m.selected = slot;
            e.getWhoClicked().sendMessage("Ahora haz clic en la posición con la que se intercambia.");
        } else {
            Collections.swap(m.team.order, m.selected, slot);
            m.selected = -1;
            fill(m);
            save();
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private void fill(Menu m) {
        m.inv.clear();
        for (int i = 0; i < m.team.order.size() && i < 54; i++) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(m.team.order.get(i)));
            meta.setDisplayName((i + 1) + ". " + name(m.team.order.get(i)));
            head.setItemMeta(meta);
            m.inv.setItem(i, head);
        }
    }

    // ---------- comandos ----------

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) return false;
        String sub = a[0].toLowerCase();

        if (sub.equals("inv")) {
            if (!(s instanceof Player)) return true;
            Team t = teamOf(((Player) s).getUniqueId());
            Player holder = t == null || !t.running ? null : Bukkit.getPlayer(t.current);
            if (holder == null) { s.sendMessage("No hay partida activa."); return true; }
            Menu m = new Menu(null);
            m.inv = Bukkit.createInventory(m, 45, "Inventario del equipo");
            m.inv.setContents(Arrays.copyOf(holder.getInventory().getContents(), 45));
            ((Player) s).openInventory(m.inv);
            return true;
        }

        if (!s.hasPermission("controlswap.admin")) { s.sendMessage("Sin permiso."); return true; }

        if (sub.equals("list")) {
            for (Team t : teams.values()) {
                StringBuilder b = new StringBuilder(t.color + t.name + ChatColor.RESET + ":");
                for (UUID id : t.order) b.append(' ').append(name(id)).append(t.bench.contains(id) ? "(banca)" : "");
                s.sendMessage(b.toString());
            }
            return true;
        }
        if (a.length < 2) return false;

        if (sub.equals("create")) {
            if (!a[1].matches("[A-Za-z0-9_-]+") || teams.containsKey(a[1])) {
                s.sendMessage("Nombre inválido o repetido.");
                return true;
            }
            Team t = new Team(a[1]);
            if (a.length > 2) {
                try { t.color = ChatColor.valueOf(a[2].toUpperCase()); }
                catch (IllegalArgumentException ex) { s.sendMessage("Color desconocido, uso blanco."); }
            }
            teams.put(t.name, t);
            save();
            s.sendMessage("Equipo creado.");
            return true;
        }

        if (sub.equals("removeplayer") || sub.equals("bench")) {
            OfflinePlayer target = null;
            Team t = null;
            for (Team each : teams.values()) {
                for (UUID id : each.order) {
                    if (a[1].equalsIgnoreCase(name(id))) { target = Bukkit.getOfflinePlayer(id); t = each; }
                }
            }
            if (t == null) { s.sendMessage("Ese jugador no está en un equipo."); return true; }
            UUID id = target.getUniqueId();
            if (sub.equals("removeplayer")) {
                if (t.running) { s.sendMessage("Detén el equipo primero."); return true; }
                t.order.remove(id);
                t.bench.remove(id);
            } else {
                if (a.length < 3) return false;
                if (Boolean.parseBoolean(a[2])) {
                    t.bench.add(id);
                    if (t.running && id.equals(t.current)) rotate(t);
                } else t.bench.remove(id);
            }
            save();
            s.sendMessage("Listo.");
            return true;
        }

        Team t = teams.get(a[1]);
        if (t == null) { s.sendMessage("No existe ese equipo."); return true; }

        switch (sub) {
            case "addplayer":
                for (int i = 2; i < a.length; i++) {
                    Player p = Bukkit.getPlayerExact(a[i]);
                    if (p == null || teamOf(p.getUniqueId()) != null) {
                        s.sendMessage(a[i] + ": desconectado o ya tiene equipo.");
                        continue;
                    }
                    t.order.add(p.getUniqueId());
                    if (t.running) { backup(p); makeWaiting(p); }
                    s.sendMessage(a[i] + " añadido.");
                }
                break;
            case "order":
                if (!(s instanceof Player)) return true;
                Menu m = new Menu(t);
                m.inv = Bukkit.createInventory(m, 54, "Orden: " + t.name);
                fill(m);
                ((Player) s).openInventory(m.inv);
                break;
            case "start":
                start(t, s);
                break;
            case "stop":
                if (t.running) stop(t);
                s.sendMessage("Equipo detenido.");
                break;
            case "period":
                if (a.length < 3 || !a[2].matches("\\d{1,7}") || Integer.parseInt(a[2]) < 20) {
                    s.sendMessage("Usa al menos 20 ticks.");
                    return true;
                }
                t.period = Integer.parseInt(a[2]);
                t.left = t.period;
                s.sendMessage("Turno: " + t.period + " ticks.");
                break;
            case "blindness":
                if (a.length < 3) return false;
                t.blindness = Boolean.parseBoolean(a[2]);
                s.sendMessage("Ceguera: " + t.blindness);
                break;
            default:
                return false;
        }
        save();
        return true;
    }
}
