LastHit - Fabric 1.21.11, mod phía client (bỏ vào thư mục mods như Meteor)

CÁCH 1: BUILD TRÊN MÁY (cần JDK 21)
  gradle wrapper --gradle-version 9.2.1     (1 lần)
  ./gradlew build                            (Windows: gradlew.bat build)
  Lấy build/libs/lasthit-1.0.0.jar (KHÔNG lấy file -sources.jar)

CÁCH 2: BUILD ONLINE, KHÔNG CÀI GÌ
  Tạo repo GitHub, upload TOÀN BỘ nội dung thư mục này (nhớ cả thư mục .github),
  vào tab Actions -> chọn "build" -> Run workflow. Xong tải artifact "lasthit-jar".

CÀI VÀO GAME
  Cần Fabric Loader 0.18+ và Fabric API cho 1.21.11 trong thư mục mods, rồi bỏ lasthit-1.0.0.jar vào cùng chỗ.

DÙNG
  Phím K: bật/tắt.
  /lasthit name <tên boss>   (bắt buộc, chưa đặt tên thì mod không chém gì)
  /lasthit dmg <số>          sát thương 1 phát chém
  /lasthit margin <số>       chém sớm thêm chừng này máu để bù ping
  /lasthit reach <số>        tầm chém (mặc định 3.0)
  /lasthit skill on|off      chuột phải ngay trước khi chém
  /lasthit learn on|off      tự học sát thương từ các lần chém
  /lasthit on|off|status
