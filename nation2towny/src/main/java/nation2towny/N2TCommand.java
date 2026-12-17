package nation2towny;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.util.List;

/**
 * {@code /n2t check|import|report}
 *
 * <p><b>check を通していない状態で import は動かない。</b>
 * 「何が起きるか」を見ないまま書き込ませないための最低限の歯止め。
 */
public final class N2TCommand implements CommandExecutor {

    private final Nation2TownyMain plugin;

    public N2TCommand(Nation2TownyMain plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(ChatColor.YELLOW + "/n2t check   … 読むだけ。何が作られるかを出す");
            sender.sendMessage(ChatColor.YELLOW + "/n2t import  … 実行する（check を通したあとだけ）");
            sender.sendMessage(ChatColor.YELLOW + "/n2t report  … 直近の check の問題を全部出す");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "check" -> check(sender);
            case "import" -> doImport(sender);
            case "report" -> report(sender);
            default -> sender.sendMessage(ChatColor.RED + "check / import / report のどれか");
        }
        return true;
    }

    private void check(CommandSender sender) {
        // DB を読むので非同期。Towny には触らないので、このスレッドで完結して問題ない。
        this.plugin.getServer().getScheduler().runTaskAsynchronously(this.plugin, () -> {
            try (SourceDao dao = this.plugin.openDao()) {
                NameResolver names = this.plugin.buildNameResolver();
                sender.sendMessage(ChatColor.GRAY + "usercache から " + names.size() + " 人ぶんの名前を読み込み");

                Planner planner = new Planner(names, this.plugin.buildOptions());
                MigrationPlan plan = planner.build(
                        dao.loadNations(),
                        dao.loadCitizens(),
                        dao.loadTerritory(),
                        dao.loadAlliances(this.plugin.minAllianceMembers()));

                this.plugin.lastPlan(plan);
                for (String line : plan.renderReport(15).split("\n")) {
                    sender.sendMessage(ChatColor.AQUA + line);
                }
                if (plan.hasErrors()) {
                    sender.sendMessage(ChatColor.RED + "ERROR があるので import は実行できない。先に直すこと");
                } else {
                    sender.sendMessage(ChatColor.GREEN + "問題なし。/n2t import で実行できる"
                            + (this.plugin.dryRun() ? "（今は dry-run。書き込みはしない）" : ""));
                }
            } catch (Exception e) {
                sender.sendMessage(ChatColor.RED + "check に失敗: " + e.getClass().getSimpleName() + " " + e.getMessage());
                this.plugin.getLogger().warning("check に失敗: " + e);
            }
        });
    }

    private void doImport(CommandSender sender) {
        MigrationPlan plan = this.plugin.lastPlan();
        if (plan == null) {
            sender.sendMessage(ChatColor.RED + "先に /n2t check を実行すること");
            return;
        }
        if (plan.hasErrors()) {
            sender.sendMessage(ChatColor.RED + "ERROR が残っている。/n2t report で確認して直すこと");
            return;
        }
        if (this.plugin.refuseIfTownyNotEmpty() && !TownyWriter.townyIsEmpty()) {
            sender.sendMessage(ChatColor.RED + "Towny に既に町か国がある。移行は空の Towny に対して1回だけ行う");
            sender.sendMessage(ChatColor.RED + "承知の上なら safety.refuse-if-towny-not-empty を false にすること");
            return;
        }

        // Towny を触るので必ずメインスレッド。
        boolean dry = this.plugin.dryRun();
        sender.sendMessage(ChatColor.YELLOW + (dry ? "dry-run で実行する（書き込まない）" : "実行する。中断しないこと"));
        TownyWriter writer = new TownyWriter(this.plugin.getLogger(), dry);
        TownyWriter.Result r = writer.apply(plan);

        sender.sendMessage(ChatColor.GREEN + "町 " + r.towns() + " / 住民 " + r.residents()
                + " / チャンク " + r.townBlocks() + " / 国 " + r.nations());
        if (!r.ok()) {
            sender.sendMessage(ChatColor.RED + "失敗 " + r.failures().size() + " 件:");
            for (String f : r.failures().subList(0, Math.min(10, r.failures().size()))) {
                sender.sendMessage(ChatColor.RED + "  " + f);
            }
        } else if (!dry) {
            sender.sendMessage(ChatColor.GREEN + "完了。移行が確認できたらこのプラグインは外すこと");
        }
    }

    private void report(CommandSender sender) {
        MigrationPlan plan = this.plugin.lastPlan();
        if (plan == null) {
            sender.sendMessage(ChatColor.RED + "先に /n2t check を実行すること");
            return;
        }
        List<MigrationPlan.Problem> problems = plan.problems();
        if (problems.isEmpty()) {
            sender.sendMessage(ChatColor.GREEN + "問題なし");
            return;
        }
        sender.sendMessage(ChatColor.AQUA + "問題 " + problems.size() + " 件:");
        for (MigrationPlan.Problem p : problems) {
            ChatColor c = switch (p.severity()) {
                case ERROR -> ChatColor.RED;
                case WARN -> ChatColor.YELLOW;
                case INFO -> ChatColor.GRAY;
            };
            sender.sendMessage(c + "  " + p);
        }
    }
}
