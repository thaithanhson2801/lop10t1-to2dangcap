package vn.sodbot.commands;

import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.Permission;
import vn.sodbot.economy.GamblingService;

import java.util.List;

public final class CommandRegistrar {
    private CommandRegistrar() {
    }

    public static List<CommandData> commands() {
        DefaultMemberPermissions admins = DefaultMemberPermissions.enabledFor(Permission.ADMINISTRATOR);
        return List.of(
                Commands.slash("rules", "Đăng nội quy máy chủ")
                        .setDefaultPermissions(admins),
                Commands.slash("ruleslucemc", "Đăng nội quy LuceMC đã tóm tắt")
                        .setDefaultPermissions(admins),
                Commands.slash("noitu-setup", "Chọn kênh chơi nối từ")
                        .addOption(OptionType.CHANNEL, "channel", "Kênh dùng để chơi", true)
                        .setDefaultPermissions(admins),
                Commands.slash("noitu-reset", "Bắt đầu ván nối từ mới")
                        .setDefaultPermissions(admins),
                Commands.slash("deleteall-adminonlyuse", "Xóa và dựng lại danh mục, kênh server")
                        .setDefaultPermissions(admins),
                Commands.slash("noitu-top", "Xem bảng xếp hạng nối từ"),
                Commands.slash("say", "Để bot gửi tin nhắn vào kênh hiện tại")
                        .addOption(OptionType.STRING, "text", "Nội dung bot sẽ gửi", true)
                        .setDefaultPermissions(admins),
                Commands.slash("ticket-panel", "Đăng bảng chọn loại ticket tại kênh này")
                        .setDefaultPermissions(admins),
                Commands.slash("readonly-channels-setup", "Đặt các kênh thông tin ở chế độ chỉ xem")
                        .setDefaultPermissions(admins),
                Commands.slash("ticket-closed-list", "Liệt kê ticket đã đóng theo thứ tự cũ đến mới")
                        .addOption(OptionType.INTEGER, "count", "Số ticket muốn xem (1–25)", false)
                        .setDefaultPermissions(admins),
                Commands.slash("balance", "Admin kiểm tra số dư gambling")
                        .addOption(OptionType.USER, "user", "Người chơi (mặc định là chính bạn)", false)
                        .setDefaultPermissions(admins),
                Commands.slash("daily", "Nhận 50.000 tiền gambling mỗi ngày"),
                Commands.slash("pay", "Chuyển tiền gambling cho người khác")
                        .addOption(OptionType.USER, "user", "Người nhận", true)
                        .addOptions(new OptionData(OptionType.INTEGER, "amount", "Số tiền muốn chuyển", true)
                                .setMinValue(1)
                                .setMaxValue(GamblingService.MAX_AMOUNT)),
                Commands.slash("money-check", "Admin kiểm tra số dư của người chơi")
                        .addOption(OptionType.USER, "user", "Người chơi", true)
                        .setDefaultPermissions(admins),
                Commands.slash("money-top", "Xem top người đang sở hữu nhiều tiền nhất"),
                Commands.slash("taixiu-panel", "Admin đăng panel Tài Xỉu tại kênh này")
                        .setDefaultPermissions(admins),
                Commands.slash("baucua-panel", "Admin đăng panel Bầu Cua tại kênh này")
                        .setDefaultPermissions(admins),
                Commands.slash("money-add", "Admin cộng tiền vào ví người chơi")
                        .addOption(OptionType.USER, "user", "Người chơi", true)
                        .addOptions(new OptionData(OptionType.INTEGER, "amount", "Số tiền cần cộng", true)
                                .setMinValue(1)
                                .setMaxValue(GamblingService.MAX_AMOUNT))
                        .setDefaultPermissions(admins),
                Commands.slash("money-cut", "Admin trừ tiền trong ví người chơi")
                        .addOption(OptionType.USER, "user", "Người chơi", true)
                        .addOptions(new OptionData(OptionType.INTEGER, "amount", "Số tiền cần trừ", true)
                                .setMinValue(1)
                                .setMaxValue(GamblingService.MAX_AMOUNT))
                        .setDefaultPermissions(admins),
                Commands.slash("money-reset", "Admin reset số dư gambling của mọi người")
                        .setDefaultPermissions(admins),
                Commands.slash("code-create", "Admin tạo mã nhận tiền")
                        .addOptions(new OptionData(OptionType.INTEGER, "amount", "Số tiền mỗi lượt nhận", true)
                                        .setMinValue(1)
                                        .setMaxValue(GamblingService.MAX_AMOUNT),
                                new OptionData(OptionType.INTEGER, "uses", "Số lượt dùng tối đa", true)
                                        .setMinValue(1)
                                        .setMaxValue(1_000_000),
                                new OptionData(OptionType.STRING, "code", "Mã tùy chọn; để trống sẽ tự tạo", false)
                                        .setMaxLength(32))
                        .setDefaultPermissions(admins),
                Commands.slash("code-panel", "Admin đăng panel nhập mã nhận tiền")
                        .setDefaultPermissions(admins)
        );
    }
}
