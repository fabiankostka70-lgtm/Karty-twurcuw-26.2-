package pl.karty;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import java.util.*;

public class KartyPlugin extends JavaPlugin implements Listener {
    enum Rzadkosc {
        ZWYKLA("Zwykła", "zwykłą", NamedTextColor.GRAY),
        RZADKA("Rzadka", "rzadką", NamedTextColor.AQUA),
        EPICKA("Epicka", "epicką", NamedTextColor.LIGHT_PURPLE),
        LEGENDARNA("Legendarna", "legendarną", NamedTextColor.GOLD);
        final String nazwa, biernik; final NamedTextColor kolor;
        Rzadkosc(String n, String b, NamedTextColor k) { nazwa = n; biernik = b; kolor = k; }
    }
    record Tworca(String nazwa, String nick, Rzadkosc rzadkosc, String opis, int model) {}

    private final List<Tworca> tworcy = new ArrayList<>();
    private final Map<UUID, List<ItemStack>> czekajace = new HashMap<>();
    private final Set<Entity> wyswietlane = new HashSet<>();
    private final Random los = new Random();
    private NamespacedKey paczkaKey, kartaKey;

    @Override public void onEnable() {
        saveDefaultConfig();
        paczkaKey = new NamespacedKey(this, "paczka");
        kartaKey = new NamespacedKey(this, "karta");
        for (Map<?, ?> m : getConfig().getMapList("tworcy")) {
            int model = m.get("model") instanceof Number n ? n.intValue() : 0;
            Tworca t = new Tworca((String) m.get("nazwa"), (String) m.get("nick"),
                    Rzadkosc.valueOf((String) m.get("rzadkosc")), (String) m.get("opis"), model);
            tworcy.add(t);
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override public void onDisable() {
        Bukkit.getOnlinePlayers().forEach(this::wydaj);
        wyswietlane.forEach(Entity::remove);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 0 || !a[0].equalsIgnoreCase("daj")) return false;
        Player cel = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player p ? p : null;
        if (cel == null) { s.sendMessage("Nie ma takiego gracza."); return true; }
        int ile = 1;
        if (a.length > 2) try { ile = Math.clamp(Integer.parseInt(a[2]), 1, 64); }
        catch (NumberFormatException e) { return false; }
        ItemStack paczka = new ItemStack(Material.PAPER, ile);
        paczka.editMeta(m -> {
            m.displayName(tekst("Paczka kart", NamedTextColor.GREEN));
            m.lore(List.of(tekst("Kliknij PPM, aby otworzyć", NamedTextColor.GRAY)));
            m.setEnchantmentGlintOverride(true);
            m.getPersistentDataContainer().set(paczkaKey, PersistentDataType.BOOLEAN, true);
        });
        cel.getInventory().addItem(paczka).values().forEach(i -> cel.getWorld().dropItem(cel.getLocation(), i));
        return true;
    }

    private static Component tekst(String s, NamedTextColor k) {
        return Component.text(s, k).decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler public void klik(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick()) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()
                || !it.getItemMeta().getPersistentDataContainer().has(paczkaKey)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (czekajace.containsKey(p.getUniqueId()) || tworcy.isEmpty()) return;
        it.setAmount(it.getAmount() - 1);
        otworz(p);
    }

    private Tworca losuj() {
        Map<Rzadkosc, Integer> wagi = new EnumMap<>(Rzadkosc.class);
        for (Tworca t : tworcy)
            wagi.put(t.rzadkosc(), Math.max(1, getConfig().getInt("szanse." + t.rzadkosc(), 1)));
        int r = los.nextInt(wagi.values().stream().mapToInt(i -> i).sum());
        for (var w : wagi.entrySet()) {
            if ((r -= w.getValue()) < 0) {
                List<Tworca> pula = tworcy.stream().filter(t -> t.rzadkosc() == w.getKey()).toList();
                return pula.get(los.nextInt(pula.size()));
            }
        }
        return tworcy.getFirst();
    }

    private ItemStack karta(Tworca t) {
        ItemStack it = new ItemStack(Material.PAPER);
        it.editMeta(m -> {
            m.displayName(tekst(t.nazwa(), t.rzadkosc().kolor));
            m.lore(List.of(tekst(t.rzadkosc().nazwa, t.rzadkosc().kolor), tekst(t.opis(), NamedTextColor.GRAY)));
            if (t.model() > 0) m.setCustomModelData(t.model());
            m.getPersistentDataContainer().set(kartaKey, PersistentDataType.STRING, t.nick());
        });
        return it;
    }

    private <T extends Entity> T spawn(Location l, Class<T> typ) {
        T e = l.getWorld().spawn(l, typ, x -> x.setPersistent(false));
        wyswietlane.add(e);
        return e;
    }

    private void usun(Entity e) { e.remove(); wyswietlane.remove(e); }

    private static Transformation tr(float x, float y, float z, float sx, float sy, float sz, float kat) {
        return new Transformation(new Vector3f(x, y, z), new AxisAngle4f(kat, 0, 1, 0),
                new Vector3f(sx, sy, sz), new AxisAngle4f());
    }

    private void otworz(Player p) {
        List<Tworca> wynik = List.of(losuj(), losuj(), losuj());
        czekajace.put(p.getUniqueId(), new ArrayList<>(wynik.stream().map(this::karta).toList()));

        Vector przod = p.getLocation().getDirection().setY(0);
        if (przod.lengthSquared() < 0.01) przod = new Vector(0, 0, 1);
        przod.normalize();
        Vector bok = new Vector(-przod.getZ(), 0, przod.getX());
        Location srodek = p.getEyeLocation().add(przod.clone().multiply(2.5));
        srodek.setYaw(p.getLocation().getYaw() + 180);
        srodek.setPitch(0);

        ItemDisplay paczka = spawn(srodek, ItemDisplay.class);
        paczka.setItemStack(new ItemStack(Material.PAPER));
        Vector doGracza = przod.clone().multiply(-0.06);

        new BukkitRunnable() {
            int tick = 0;
            @Override public void run() {
                if (tick < 30) {
                    float s = 0.8f + tick / 60f;
                    paczka.setTransformation(tr(tick % 4 < 2 ? 0.05f : -0.05f, 0, 0, s, s, s, 0));
                    if (tick % 6 == 0) p.playSound(p, Sound.UI_BUTTON_CLICK, 0.5f, 0.8f + tick / 30f);
                    tick += 2;
                    return;
                }
                cancel();
                usun(paczka);
                p.getWorld().spawnParticle(Particle.FIREWORK, srodek, 40, 0.3, 0.3, 0.3, 0.08);
                p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
                List<Entity> karty = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    Tworca t = wynik.get(i);
                    Location l = srodek.clone().add(bok.clone().multiply((i - 1) * 1.2));
                    karty.add(blok(l, Material.DARK_OAK_PLANKS, -0.45f, -0.6f, -0.04f, 0.9f, 1.2f, 0.03f));
                    karty.add(blok(l, Material.LIGHT_BLUE_CONCRETE, -0.38f, -0.53f, -0.02f, 0.76f, 1.06f, 0.02f));
                    karty.add(blok(l, Material.LIME_CONCRETE, -0.38f, -0.53f, -0.01f, 0.76f, 0.25f, 0.02f));
                    ItemDisplay glowa = spawn(l.clone().add(doGracza), ItemDisplay.class);
                    glowa.setItemStack(karta(t));
                    glowa.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                    float kat = (float) Math.toRadians(getConfig().getDouble("obrot-glowy", 0));
                    glowa.setTransformation(tr(0, 0, 0, 0.9f, 0.9f, 0.3f, kat));
                    TextDisplay napis = spawn(l.clone().add(0, 0.68, 0), TextDisplay.class);
                    napis.setBillboard(Display.Billboard.CENTER);
                    napis.text(Component.text(t.nazwa(), NamedTextColor.WHITE).appendNewline()
                            .append(Component.text(t.rzadkosc().nazwa, t.rzadkosc().kolor)));
                    karty.add(glowa);
                    karty.add(napis);
                    if (t.rzadkosc().ordinal() >= Rzadkosc.EPICKA.ordinal())
                        Bukkit.broadcast(Component.text("★ ", NamedTextColor.GOLD)
                                .append(Component.text(p.getName() + " wylosował ", NamedTextColor.GRAY))
                                .append(Component.text(t.rzadkosc().biernik, t.rzadkosc().kolor))
                                .append(Component.text(" kartę ", NamedTextColor.GRAY))
                                .append(Component.text(t.nazwa() + "!", NamedTextColor.WHITE)));
                }
                Bukkit.getScheduler().runTaskLater(KartyPlugin.this, () -> {
                    karty.forEach(KartyPlugin.this::usun);
                    wydaj(p);
                }, 100);
            }
        }.runTaskTimer(this, 0, 2);
    }

    private BlockDisplay blok(Location l, Material m, float x, float y, float z, float sx, float sy, float sz) {
        BlockDisplay b = spawn(l, BlockDisplay.class);
        b.setBlock(m.createBlockData());
        b.setTransformation(tr(x, y, z, sx, sy, sz, 0));
        return b;
    }

    private void wydaj(Player p) {
        List<ItemStack> karty = czekajace.remove(p.getUniqueId());
        if (karty == null) return;
        karty.forEach(k -> p.getInventory().addItem(k).values()
                .forEach(i -> p.getWorld().dropItem(p.getLocation(), i)));
    }
    @EventHandler public void wyjscie(PlayerQuitEvent e) { wydaj(e.getPlayer()); }

    @EventHandler public void stawianie(BlockPlaceEvent e) {
        ItemStack it = e.getItemInHand();
        if (it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(kartaKey)) e.setCancelled(true);
    }
}
    
