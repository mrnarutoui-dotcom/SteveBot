# SteveBot (Paper 1.21.1)

بات AI شبیه پلیر واقعی: چوب/سنگ/آهن/الماس ماین میکنه، craft و smelt، خونه میسازه، آبسیدین و پورتال ندر میسازه،
میره ندر نداریت میگیره، PvP بلده، میمیره ریسپاون میشه و آیتماشو برمیداره، تو چت جواب میده و شوخی میکنه.

## نیازمندی سرور
- Paper 1.21.1 + Java 21
- پلاگین **Citizens** (نسخه ی 1.21.1 از https://ci.citizensnpcs.co ) -- حتما نصب باشه

## بیلد از روی گوشی (بدون لپ‌تاپ)
1. تو github.com یه repo جدید بساز.
2. همه ی فایل‌های این پوشه رو آپلود کن. پوشه ی `.github/workflows/build.yml` رو اگه آپلود نشد، دستی با
   Add file > Create new file بساز، اسمش رو `.github/workflows/build.yml` بذار و محتوای فایل رو بچسبون.
3. تب Actions > build > Run workflow. بعد از ~2 دقیقه تو Artifacts فایل SteveBot.zip رو دانلود کن، jar داخلشه.
4. jar رو بنداز تو plugins سرور، سرور رو ریستارت کن.
اگه بیلد ارور داد، متن ارور رو برام بفرست تا درست کنم.

## دستورات (/bot - نیاز به stevebot.admin)
spawn [name] | remove [name|all] | list | tp | come | follow | stay
goal <wood|stone|coal|iron|flint|house|diamond|obsidian|portal|nether|netherite|idle>
pvp <off|retaliate|aggressive> | target <player> | say <text> | inv | reload
auto-spawn و بقیه تنظیمات تو plugins/SteveBot/config.yml
