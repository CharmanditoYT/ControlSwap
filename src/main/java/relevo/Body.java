package relevo;

import java.util.ArrayList;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffect;

/** Pasa el "cuerpo" completo de un jugador a otro. */
final class Body {
    static void move(Player from, Player to) {
        from.closeInventory(); // devuelve el item del cursor y de la mesa de crafteo
        to.closeInventory();

        Location loc = from.getLocation();
        Entity vehicle = from.getVehicle();
        org.bukkit.util.Vector velocity = from.getVelocity();
        float fall = from.getFallDistance();
        boolean flying = from.isFlying();
        if (vehicle != null) from.leaveVehicle();

        to.setSpectatorTarget(null);
        to.setGameMode(from.getGameMode());
        to.teleport(loc);

        to.getInventory().setContents(from.getInventory().getContents());
        to.getInventory().setHeldItemSlot(from.getInventory().getHeldItemSlot());
        to.getEnderChest().setContents(from.getEnderChest().getContents());

        for (PotionEffect e : new ArrayList<>(to.getActivePotionEffects())) to.removePotionEffect(e.getType());
        for (PotionEffect e : from.getActivePotionEffects()) to.addPotionEffect(e);

        double max = from.getAttribute(Attribute.GENERIC_MAX_HEALTH).getBaseValue();
        to.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(max);
        double limit = to.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue();
        to.setHealth(Math.min(from.getHealth(), limit));
        to.setAbsorptionAmount(from.getAbsorptionAmount());
        to.setFoodLevel(from.getFoodLevel());
        to.setSaturation(from.getSaturation());
        to.setExhaustion(from.getExhaustion());
        to.setLevel(from.getLevel());
        to.setExp(from.getExp());
        to.setTotalExperience(from.getTotalExperience());
        to.setFireTicks(from.getFireTicks());
        to.setRemainingAir(from.getRemainingAir());
        to.setNoDamageTicks(from.getNoDamageTicks());
        to.setBedSpawnLocation(from.getBedSpawnLocation(), true);
        to.setAllowFlight(from.getAllowFlight());
        if (from.getAllowFlight()) to.setFlying(flying);
        to.setFallDistance(fall);
        to.setVelocity(velocity);
        if (vehicle != null) vehicle.addPassenger(to);

        for (World w : Bukkit.getWorlds()) {
            for (LivingEntity e : w.getLivingEntities()) {
                if (e instanceof Mob && from.equals(((Mob) e).getTarget())) ((Mob) e).setTarget(to);
                if (e instanceof Tameable) {
                    Tameable t = (Tameable) e;
                    if (t.getOwner() != null && t.getOwner().getUniqueId().equals(from.getUniqueId())) t.setOwner(to);
                }
            }
        }
    }
}
