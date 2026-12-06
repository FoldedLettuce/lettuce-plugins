package xyz.foldedlettuce.lettucecore;

import java.util.List;
import java.util.UUID;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.ServicePriority;

/** How ChestShop, BentoBox and placeholders reach our money. Only loaded when Vault is installed. */
@SuppressWarnings("deprecation") // Vault still requires the name-based methods
final class VaultEconomy implements Economy {
    private final Money money;

    private VaultEconomy(Money money) {
        this.money = money;
    }

    static void register(LettuceCore plugin, Money money) {
        Bukkit.getServicesManager().register(Economy.class, new VaultEconomy(money), plugin, ServicePriority.Highest);
    }

    private static EconomyResponse ok(double amount, double balance) {
        return new EconomyResponse(amount, balance, ResponseType.SUCCESS, null);
    }

    private static EconomyResponse fail(String why) {
        return new EconomyResponse(0, 0, ResponseType.FAILURE, why);
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "No banks");
    }

    private UUID id(String name) {
        UUID found = money.byName(name);
        // accounts that aren't real players (shop or tax accounts) still need somewhere to live
        return found != null ? found : Bukkit.getOfflinePlayer(name).getUniqueId();
    }

    private double balance(UUID id) {
        return money.get(id);
    }

    private EconomyResponse change(UUID id, double amount, boolean take) {
        if (!Double.isFinite(amount) || amount < 0) return fail("Bad amount");
        if (!money.change(id, take ? -amount : amount)) return fail("Insufficient funds");
        return ok(amount, money.get(id));
    }

    private boolean create(UUID id, String name) {
        money.remember(id, name);
        if (!money.has(id)) money.set(id, 0);
        return true;
    }

    @Override public boolean isEnabled() { return true; }
    @Override public String getName() { return "LettuceCore"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return 2; }
    @Override public String format(double amount) { return Money.format(amount); }
    @Override public String currencyNamePlural() { return "dollars"; }
    @Override public String currencyNameSingular() { return "dollar"; }

    @Override public boolean hasAccount(String name) { return money.has(id(name)); }
    @Override public boolean hasAccount(OfflinePlayer p) { return money.has(p.getUniqueId()); }
    @Override public boolean hasAccount(String name, String world) { return hasAccount(name); }
    @Override public boolean hasAccount(OfflinePlayer p, String world) { return hasAccount(p); }

    @Override public double getBalance(String name) { return balance(id(name)); }
    @Override public double getBalance(OfflinePlayer p) { return balance(p.getUniqueId()); }
    @Override public double getBalance(String name, String world) { return getBalance(name); }
    @Override public double getBalance(OfflinePlayer p, String world) { return getBalance(p); }

    @Override public boolean has(String name, double amount) { return getBalance(name) >= amount; }
    @Override public boolean has(OfflinePlayer p, double amount) { return getBalance(p) >= amount; }
    @Override public boolean has(String name, String world, double amount) { return has(name, amount); }
    @Override public boolean has(OfflinePlayer p, String world, double amount) { return has(p, amount); }

    @Override public EconomyResponse withdrawPlayer(String name, double a) { return change(id(name), a, true); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, double a) { return change(p.getUniqueId(), a, true); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double a) { return withdrawPlayer(name, a); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, String world, double a) { return withdrawPlayer(p, a); }

    @Override public EconomyResponse depositPlayer(String name, double a) { return change(id(name), a, false); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer p, double a) { return change(p.getUniqueId(), a, false); }
    @Override public EconomyResponse depositPlayer(String name, String world, double a) { return depositPlayer(name, a); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer p, String world, double a) { return depositPlayer(p, a); }

    @Override public boolean createPlayerAccount(String name) { return create(id(name), name); }
    @Override public boolean createPlayerAccount(OfflinePlayer p) { return create(p.getUniqueId(), p.getName()); }
    @Override public boolean createPlayerAccount(String name, String world) { return createPlayerAccount(name); }
    @Override public boolean createPlayerAccount(OfflinePlayer p, String world) { return createPlayerAccount(p); }

    @Override public EconomyResponse createBank(String name, String player) { return noBanks(); }
    @Override public EconomyResponse createBank(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse deleteBank(String name) { return noBanks(); }
    @Override public EconomyResponse bankBalance(String name) { return noBanks(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, String player) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, String player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) { return noBanks(); }
    @Override public List<String> getBanks() { return List.of(); }
}
