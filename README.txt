LastHit - Fabric 1.21.11, mod phía client (bỏ vào thư mục mods như Meteor)

BUILD ONLINE (không cài gì): upload toàn bộ thư mục lên GitHub (kèm .github), tab Actions -> build -> tải artifact lasthit-jar.
BUILD TRÊN MÁY (JDK 21): gradle wrapper --gradle-version 9.2.1 ; ./gradlew build ; lấy build/libs/lasthit-1.0.0.jar (không lấy -sources.jar)

CÀI: Fabric Loader 0.18+ và Fabric API cho 1.21.11 + lasthit-1.0.0.jar trong thư mục mods.

DÙNG
  Phím -      : mở menu (đổi phím ở Cài đặt > Điều khiển > LastHit)
  K           : bật/tắt TỰ ĐỘNG boss
  Tab Boss    : mỗi dòng D1..D5, WBO (D4 có 2 boss): nút BẬT/TẮT, tên boss, THÔNG BÁO RIÊNG của boss đó,
                tọa độ (bấm để lấy chỗ đang đứng), số ưu tiên
  Tab Misc    : Webhook BẬT/TẮT + link, sát thương 1 phát (last hit), hệ số vào canh (mặc định 3),
                bù ping, tầm chém, tốc độ bay, số entity tối đa mỗi lần chém, đánh mọi entity trong tầm, chuột phải,
                nút "Copy tọa độ đang đứng", nút "Liệt kê entity quanh" (in ra chat id/loại/tên/máu)
  Cấu hình lưu ở .minecraft/config/lasthit.json

CÁCH HOẠT ĐỘNG
  Có thông báo (chứa từ khóa + tên boss + "xuất hiện") -> /dN (hoặc /wbo) -> /fly -> bay tới tọa độ -> tìm boss ->
  bay ra sau lưng 1 block -> chờ máu <= dmg x hệ số -> chuột phải (nếu bật) rồi chém tới chết.
  Chết thì hồi sinh, warp lại, bay lại. Máu <= dmg thì chém last-hit.
