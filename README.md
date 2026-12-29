# SOD Discord Bot (Java + JDA)

Bot dùng JDA 5, Java 17 và Maven. Các file `config.json` và `words.json` được đọc lúc khởi động, nên có thể sửa nội dung mà không cần build lại.

## 1. Tạo ứng dụng và bot trên Discord

1. Mở [Discord Developer Portal](https://discord.com/developers/applications), tạo application, rồi vào **Bot** và thêm bot.
2. Nếu token đã từng được gửi trong chat, hãy bấm **Reset Token** để vô hiệu hóa token cũ. Không gửi token mới cho bất kỳ ai.
3. Ở trang **Bot**, bật **Message Content Intent** và lưu thay đổi.
4. Để mời bot vào server, vào **OAuth2 → URL Generator**, chọn scopes `bot` và `applications.commands`. Cấp tối thiểu các quyền bot cần: **View Channels**, **Send Messages**, **Add Reactions** và **Read Message History**. Mở URL được tạo và chọn server của bạn.

Bot dùng intent `GUILD_MESSAGES` và `MESSAGE_CONTENT`. Trong JDA, cấu hình đúng là `GatewayIntent.GUILD_MESSAGES` và `GatewayIntent.MESSAGE_CONTENT`; `MessageCreateIntent` không phải API của JDA.

## 2. Cài công cụ

Cài **JDK 17** và **Maven 3.9+**, sau đó mở terminal tại thư mục dự án. Kiểm tra cài đặt:

```powershell
java -version
mvn -version
```

## 3. Cấu hình token

Tạo file `.env` ở thư mục gốc dự án, cùng cấp với `pom.xml`, với nội dung:

```dotenv
DISCORD_TOKEN=TOKEN_MOI_CUA_BAN
DELETEALL_PASSWORD=MAT_KHAU_RIENG_DO_BAN_TU_DAT
```

Thay phần bên phải bằng token mới, không thêm dấu ngoặc kép. Chương trình cũng đọc file `Token.env` để tương thích với file hiện có. Cả hai tên file đều nằm trong `.gitignore`; không commit, gửi hoặc đăng nội dung của chúng. Có thể thay `.env` bằng biến môi trường `DISCORD_TOKEN`.
`DELETEALL_PASSWORD` chỉ dùng để xác nhận lệnh phá hủy cấu trúc server; hãy đặt một mật khẩu riêng, không dùng lại mật khẩu tài khoản Discord.
Do sử dụng kho từ GPL-3.0, dự án và dữ liệu đi kèm được phân phối theo GPL-3.0; xem [LICENSE](./LICENSE).

## 4. Cấu hình nội quy và từ điển

- Sửa `bannerUrl` trong `config.json` thành URL HTTPS công khai của ảnh banner. `/rules` cần URL này; embed banner và các embed nội quy đều dùng viền xanh `#00FF66`.
- Sửa `serverName`, `rulesTitle`, `rulesMarkdown`, `termsUrl`, `privacyUrl` để cập nhật nội dung. Nội dung dài sẽ tự chia sang embed nối tiếp để không vượt giới hạn Discord.
- `resetOnFail` là `false` mặc định. Đặt `true` để khi có lượt sai, bot tự bắt đầu ván mới bằng từ ngẫu nhiên.
- `words.json` chứa kho từ tiếng Việt hai tiếng dựa trên [Từ điển mở tiếng Việt](https://github.com/undertheseanlp/dictionary), được phân phối theo GPL-3.0; xem [THIRD-PARTY-NOTICES.md](./THIRD-PARTY-NOTICES.md). Có thể tự thêm/bớt mục; mỗi từ phải gồm đúng hai tiếng chữ cái, ngăn cách bằng một dấu cách. Dữ liệu được chuẩn hóa NFC và chữ thường.
- Dữ liệu kênh, ván hiện tại, các từ đã dùng và điểm được lưu tại `data/game-state.json`. Không xóa file này nếu muốn giữ dữ liệu.

## 5. Build và chạy

Tại thư mục chứa `pom.xml`:

```powershell
mvn clean package
java -jar target\sod-discord-bot.jar
```

Hoặc chạy file `run-bot.bat` bằng cách nhấp đúp, hay gọi từ CMD:

```cmd
run-bot.bat
```

File này tự build bằng Maven trước khi chạy bot. Hãy bảo đảm đã cài JDK 17 và đặt `.env` hoặc `Token.env` cạnh file batch. Nếu giải nén Maven vào thư mục `apache-maven-3.10.3` cạnh `run-bot.bat`, file sẽ tự dùng Maven đó; nếu không, Maven cần có trong `Path`.

Để dừng bot, nhấn `Ctrl+C`. Slash commands được đăng ký theo từng server để hiện ngay sau khi khởi động; bot cũng xóa bản đăng ký toàn cục cũ để tránh hiện lệnh trùng hai lần. Nếu danh sách lệnh cũ còn trong ứng dụng Discord, hãy tải lại ứng dụng.

### Triển khai trên VPS Ubuntu/Debian

Upload thư mục dự án hoặc ít nhất JAR, `config.json`, `words.json`, `data/` và `.env` lên VPS. Chạy:

```bash
sudo bash setup-discord-bot-vps.sh /duong/dan/thu_muc_bot
```

Script tạo user hệ thống `discordbot`, file dịch vụ `sod-discord-bot.service`, thư mục `/opt/bot_discord` và chạy bot tự động khởi động lại. Sửa `.env` bằng `sudo nano /opt/bot_discord/.env`; cần có `DISCORD_TOKEN` và `DELETEALL_PASSWORD`.

Lệnh thường dùng:

```bash
sudo systemctl status sod-discord-bot
sudo systemctl restart sod-discord-bot
sudo journalctl -u sod-discord-bot -f
```

## 6. Dùng bot

- `/rules`: chỉ Administrator; đăng embed banner và một hoặc nhiều embed nội quy.
- `/noitu-setup channel:#kenh`: chỉ Administrator; chọn kênh chơi và bắt đầu ván mới.
- `/noitu-reset`: chỉ Administrator; chủ động bắt đầu lại ván trong kênh đã cài, không xóa điểm đã tích lũy.
- `/readonly-channels-setup`: chỉ Administrator; đặt các kênh `welcome`, `hướng-dẫn`, `rules`, `thông-báo`, `booster`/`boost-server`, `giveaway` và `hỗ-trợ` ở chế độ chỉ xem. Thành viên vẫn xem và thả reaction được, nhưng không gửi tin hoặc tạo thread; bot và Administrator vẫn đăng tin. Lệnh này áp dụng trực tiếp lên các kênh hiện có, không xóa server; `/deleteall-adminonlyuse` cũng tạo các kênh này với quyền chỉ xem. Bot cần quyền **Manage Roles**.
- `/deleteall-adminonlyuse`: chỉ Administrator; mở hộp nhập `DELETEALL_PASSWORD` và yêu cầu gõ `XOA` để xác nhận. Lệnh xóa các kênh, danh mục và role thường mà bot có quyền quản lý, rồi dựng lại `Main` (welcome, hướng dẫn, rules, thông báo, boost-server, giveaway), `Khu Chat Chung` (chat-chung, chat-game, lệnh-bot, hỗ-trợ), `Khu Voice` (sảnh-chờ, voice-1, voice-2, afk) và category kỹ thuật `Tickets-Closed`. Bot tự cập nhật category ticket, gắn nối từ vào `chat-chung` và xóa các `ticketManagerRoleIds` cũ khỏi `config.json` để tránh ID role lỗi thời. Lịch sử trong kênh bị xóa không thể khôi phục. Discord không cho bot xóa `@everyone`, role của chính bot hoặc role do tích hợp quản lý; role cao hơn role bot cũng được giữ lại. Lệnh bị chặn nếu server còn vòng cược chưa quyết toán. Sau khi chạy, hãy thiết lập lại role và đăng lại các panel cần dùng (`/ticket-panel`, `/taixiu-panel`, `/baucua-panel`). Bot cần quyền **Manage Channels** và **Manage Roles**.
- `/noitu-top`: xem 10 người có nhiều lượt đúng nhất trong server.
- Khi nối đúng, bot nhắc tiếng cần nối và điểm hiện tại. Nếu không còn từ chưa dùng để nối tiếp, người vừa nối thắng ván và bot tự mở ván mới bằng một từ có ít nhất một đường nối tiếp. Từ mở màn được chọn ngẫu nhiên trong toàn bộ từ điển có thể chơi. Lượt sai không kết thúc ván trừ khi `resetOnFail` được bật.
- `/say text:<nội dung>`: chỉ Administrator; gửi tin nhắn vào kênh đang dùng lệnh, không ping mention tự động.
- `/daily`: mọi người nhận **50.000** mỗi ngày theo ngày Việt Nam (UTC+7); chỉ nhận một lần mỗi ngày.
- `/balance`: xem số dư ví của mình.
- `/pay user:<người nhận> amount:<số tiền>`: mọi người có thể chuyển tiền cho người khác; không thể chuyển cho chính mình hoặc bot.
- `/taixiu-panel` và `/baucua-panel`: chỉ Admin; đăng panel trò chơi vào kênh hiện tại. Mọi người chọn nút trên panel rồi nhập số tiền cược trong form (tối thiểu **10.000**). Mỗi panel có vòng cược chung: đồng hồ 30 giây bắt đầu khi có cược đầu tiên, mỗi người chỉ cược một lần trong vòng đó, và tất cả người chơi nhận cùng một kết quả sau khi vòng đóng. Kết quả sửa trực tiếp embed của panel hiện có, giữ nguyên nút chơi và không gửi tin nhắn mới. Tài/Xỉu dùng ba xúc xắc; bộ ba thua. Thắng Tài/Xỉu lời 1:1. Bầu Cua lời bằng số tiền cược nhân số mặt trùng (1 mặt: 1 lần cược, 2 mặt: 2 lần, 3 mặt: 3 lần). Vòng đang mở và cược được lưu để bot tiếp tục quyết toán sau khi khởi động lại.
- `/money-add user:<người chơi> amount:<số tiền>`, `/money-cut user:<người chơi> amount:<số tiền>` và `/money-reset`: chỉ Administrator; mỗi thao tác cần xác nhận mật khẩu trong hộp thoại riêng. Reset đưa số dư mọi người về 0, hủy vòng cược đang mở, nhưng giữ lịch nhận tiền ngày và mã quà.
- `/code-create amount:<số tiền> uses:<số lượt> code:<mã tùy chọn>`: chỉ Administrator và cần mật khẩu; nếu bỏ trống mã thì bot tự sinh mã.
- `/code-panel`: Admin đăng panel nhập mã tại kênh hiện tại. Nút panel mở form nhập mã; chỉ Admin dùng được, không cần mật khẩu. Mỗi tài khoản chỉ nhập mỗi mã một lần.
- Ví và mã được lưu trong `data/gambling-state.json`, tồn tại qua lần khởi động lại. Không xóa file này nếu muốn giữ dữ liệu.
- `/ticket-panel`: Admin đăng bảng chọn ticket công khai ngay tại kênh đang dùng lệnh. Thành viên chọn **Partner**, **Hỗ trợ** hoặc **Khác – Ý kiến** để mở một kênh riêng; kênh chỉ hiển thị với người tạo, Admin và role quản lý cấu hình trong `ticketManagerRoleIds`. Mỗi người chỉ có một ticket đang mở.
- Khi đóng, bot ghi thời gian Việt Nam, đổi tên kênh và chuyển ticket sang `ticketClosedCategoryId`. Tin nhắn lưu trữ có nút **Xóa ticket vĩnh viễn** (chỉ Admin/quản lý, có bước xác nhận). `/ticket-closed-list count:<1–25>` liệt kê ticket từ cũ nhất đến mới nhất.
- Khi khởi động, bot tự chuyển các kênh ticket cũ có tên `closed-*` vào category lưu trữ nếu chúng còn nằm ở category khác.
- Nút đóng ticket dùng ID tĩnh và dữ liệu chủ ticket lưu trên channel, nên vẫn hoạt động sau khi bot khởi động lại. Các nút cũ `close_ticket` và `ticket_close` cũng được hỗ trợ.

Ticket được tạo trong category có ID `ticketCategoryId` trong `config.json`. Để tạo ticket, bot cần quyền **Manage Channels**, **View Channels**, **Send Messages**, **Read Message History**, **Embed Links** và **Attach Files** trong category đó. Các role trong `ticketManagerRoleIds` được thêm quyền xem và được ping mỗi khi có ticket mới.

Bot chỉ nhận tin nhắn người dùng trong kênh đã cấu hình. Từ hợp lệ phải có trong `words.json`, nối tiếng cuối của từ trước, không được trùng từ đã dùng và không được để cùng một người đi hai lượt liền nhau. Bot thả ✅ khi đúng; khi sai sẽ thả ❌ và trả lời lý do. Lời nhắc của bot được tự xóa sau 5 giây.

## Lỗi thường gặp

- **Thiếu token**: kiểm tra `.env`/`Token.env` có dòng `DISCORD_TOKEN=...`.
- **Bot không đọc được nội dung tin nhắn**: bật Message Content Intent trong Developer Portal, rồi khởi động lại bot.
- **Bot không thả reaction hoặc gửi được nội dung**: kiểm tra quyền của bot tại kênh.
- **Không lưu được ván**: đảm bảo chương trình có quyền ghi vào thư mục dự án.
