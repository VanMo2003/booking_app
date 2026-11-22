# Khởi động lại sau khi bật máy

Làm theo thứ tự từ trên xuống mỗi lần bật máy. Mọi lệnh chạy trong **PowerShell** — dấu nhắc phải là
`PS ...>`. Nếu thấy `C:\Users\...>` (không có `PS`) là đang ở Command Prompt, gõ `powershell` để chuyển.

Mọi thứ đã cài một lần (Argo CD, Secret, runner, token, domain ngrok) đều **còn nguyên sau khi tắt
máy**. Mỗi lần bật máy chỉ cần bật lại các tiến trình, không cài lại gì. Pod `ngrok` (URL public) nằm
trong cụm nên **tự chạy lại cùng minikube** — không phải mở cửa sổ nào cho nó.

> **Ngrok hiện đang TẮT** (`replicas: 0` trong `k8s/base/ngrok.yaml`): khi tunnel mở, 9/14 tài khoản —
> gồm `admin123`/`admin123` — đăng nhập được từ Internet bằng mật khẩu có sẵn trong repo, và khoá ký JWT
> của cụm là khoá từng nằm công khai trong `docker-compose.yml`. Trước khi bật lại, làm đủ ba việc ở mục
> *Ngrok đang TẮT* trong [`README.md`](README.md). Trong lúc tắt, bỏ qua bước 6 và dòng `ngrok-...` ở bước 4.

---

## Ba cách chạy backend trên máy này

Dễ nhầm nhất là gọi nhầm cổng rồi thắc mắc sao dữ liệu khác. Mỗi cách có **database riêng**:

| Cách chạy | Địa chỉ API | Database |
|---|---|---|
| IntelliJ | `http://localhost:8080/booking-app/api/v1` | MySQL cài trên Windows, cổng 3306 |
| Docker Compose | `http://localhost/booking-app/api/v1` | MySQL trong container `booking-db`, cổng 3307 |
| **Kubernetes (file này)** | `https://cymbiform-dotty-unabsorbable.ngrok-free.dev/booking-app/api/v1` *(public, máy nào cũng gọi được)* hoặc `http://localhost:8090/booking-app/api/v1` *(qua port-forward)* | MySQL trong cụm minikube |

---

## Bước 1 — Bật Docker Desktop

Mở **Docker Desktop** từ menu Start và chờ đến khi biểu tượng cá voi ở khay hệ thống hết nhấp nháy
(khoảng 30–60 giây). minikube và runner GitLab đều chạy bên trong Docker — Docker chưa lên thì mọi
bước sau đều hỏng.

Kiểm tra:

```powershell
docker version --format '{{.Server.Version}}'
```

Phải in ra số phiên bản. Báo lỗi `error during connect` nghĩa là Docker chưa lên xong — chờ thêm rồi
chạy lại.

## Bước 2 — Vào thư mục dự án

```powershell
cd D:\datn_2026\duc\booking_app
```

## Bước 3 — Bật cụm minikube

```powershell
minikube start
```

Mất khoảng 1 phút. Dòng cuối phải là `Done! kubectl is now configured to use "minikube" cluster`.
Dòng cảnh báo `kubectl.exe is version 1.34.1 ... Kubernetes 1.37.0` bỏ qua được.

```powershell
kubectl get nodes
```

Cột `STATUS` phải là `Ready`.

## Bước 4 — Chờ Argo CD và ứng dụng lên

Sau khi bật lại, mọi pod đều khởi động lại từ đầu. Argo CD lên trước, rồi MySQL, rồi app (app mất thêm
60–90 giây vì phải chờ MySQL và nạp Spring).

```powershell
kubectl get pods -n argocd
```

Chờ đủ **7 pod `Running`**. Chạy lại lệnh vài lần nếu chưa đủ.

```powershell
kubectl get pods -n booking-dev -w
```

Chờ cả `mysql-...`, `booking-app-...` và `ngrok-...` đều `1/1 Running`, rồi bấm `Ctrl+C`.

Trong lúc chờ, app có thể báo `0/1 Running` hoặc vài lần `RESTARTS` — bình thường, vì nó khởi động trước
khi MySQL sẵn sàng. Chỉ lo khi kẹt quá 5 phút (xem mục *Khi có sự cố* bên dưới).

```powershell
kubectl get applications -n argocd
```

Phải là `Synced` và `Healthy`.

## Bước 5 — Kiểm tra runner GitLab

Runner được tạo với `--restart always` nên tự bật cùng Docker. Kiểm tra cho chắc:

```powershell
docker ps --filter name=gitlab-runner --format '{{.Names}}  {{.Status}}'
```

Phải thấy `gitlab-runner  Up ...`. Nếu không có dòng nào:

```powershell
docker start gitlab-runner
```

Trên GitLab, **booking_app → Settings → CI/CD → Runners**: runner `booking-app-local` phải có chấm
xanh. Runner tắt thì pipeline nằm chờ mãi ở trạng thái *pending*.

## Bước 6 — Kiểm tra URL public (ngrok)

*Bỏ qua bước này khi ngrok đang tắt — xem ghi chú ở đầu file.*

Pod `ngrok` tự kết nối lại với domain cố định khi cụm bật. Xem nó đã lên chưa:

```powershell
kubectl logs -n booking-dev deploy/ngrok | Select-String "started tunnel|lvl=eror"
```

Phải có dòng `started tunnel ... url=https://cymbiform-dotty-unabsorbable.ngrok-free.dev`. Có dòng
`lvl=eror` thì xem bảng *Khi có sự cố*. Pod ngrok gọi thẳng Service `booking-app` trong cụm, nên **không
cần** `minikube tunnel` hay sửa file `hosts`.

Muốn tunnel nối lại ngay (ví dụ vừa đổi mạng Wi-Fi):

```powershell
kubectl rollout restart deploy/ngrok -n booking-dev
```

## Bước 7 — Mở cổng vào cụm

Chỉ cần cho giao diện Argo CD. Cửa sổ 3 (API qua `localhost:8090`) là **tuỳ chọn** — URL public ở bước 6
đã đủ để gọi API; port-forward chỉ tiện khi muốn gọi nhanh mà không qua Internet.

Mỗi lệnh dưới đây chạy liên tục — **mỗi lệnh một cửa sổ PowerShell riêng**, để nguyên cửa sổ đó suốt
lúc làm việc. Mở cửa sổ mới: phím Windows → gõ `powershell` → Enter.

**Cửa sổ 2 — giao diện Argo CD:**

```powershell
kubectl port-forward -n argocd svc/argocd-server 8081:443
```

**Cửa sổ 3 — API của app:**

```powershell
kubectl port-forward -n booking-dev svc/booking-app 8090:80
```

Phải thấy `Forwarding from 127.0.0.1:...`. Đóng cửa sổ là mất cổng.

## Bước 8 — Kiểm tra mọi thứ chạy đúng

Quay về cửa sổ đầu tiên. Gọi qua URL public — đi được đường này nghĩa là cả app lẫn ngrok đều ổn:

```powershell
curl.exe https://cymbiform-dotty-unabsorbable.ngrok-free.dev/booking-app/api/v1/version
```

Các lệnh bên dưới dùng `localhost:8090`; không mở cửa sổ 3 thì thay bằng URL public ở trên.

```powershell
curl.exe http://localhost:8090/booking-app/api/v1/version
```

`version` là SHA của commit đang chạy. Đối chiếu với commit mới nhất của bot:

```powershell
git fetch origin; git log origin/develop --oneline -1
```

Hai SHA phải trùng nhau (8 ký tự đầu).

```powershell
curl.exe http://localhost:8090/booking-app/api/v1/actuator/health/readiness
```

Phải là `{"status":"UP"}` — app nối được database. `DOWN` nghĩa là MySQL trong cụm có vấn đề:
`kubectl get pods -n booking-dev` xem pod `mysql-...`.

```powershell
curl.exe http://localhost:8090/booking-app/api/v1/ai/status
```

Phải có `"enabled":true`.

**Giao diện Argo CD:** mở <https://localhost:8081>, bỏ qua cảnh báo chứng chỉ, đăng nhập `admin`.
Nếu chưa đổi mật khẩu, lấy mật khẩu ban đầu bằng:

```powershell
[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String((kubectl get secret argocd-initial-admin-secret -n argocd -o jsonpath='{.data.password}')))
```

Nên đổi mật khẩu trong **User Info → Update Password**, rồi xoá mật khẩu ban đầu khỏi cụm:
`kubectl delete secret argocd-initial-admin-secret -n argocd`.

**Postman / app Flutter / máy khác:** đặt `baseUrl` thành
`https://cymbiform-dotty-unabsorbable.ngrok-free.dev/booking-app/api/v1`. Mở URL này bằng trình duyệt,
lần đầu ngrok có thể hiện trang cảnh báo — bấm *Visit Site*; Postman, curl và app mobile không bị.

Callback VNPay và link trong email (`VNPAY_RETURN_URL`, `APP_PUBLIC_URL` trong `base/app.yaml`) cũng trỏ
về domain này, nên chỉ chạy đúng khi pod `ngrok` đang lên.

---

## Làm việc: sửa code rồi triển khai

Đây là toàn bộ quy trình deploy — không có `kubectl apply` nào:

```powershell
git add <cac file da sua>
```

```powershell
git commit -m "mo ta ngan gon thay doi"
```

Mỗi pipeline xanh, bot đẩy thêm một commit lên `develop` — luôn kéo về trước khi push, nếu không push sẽ
bị từ chối:

```powershell
git pull --rebase origin develop
```

```powershell
git push origin develop
```

Theo dõi pipeline tại **gitlab.com/xuanvan0309/booking_app → Build → Pipelines** (3–6 phút, ba job
`test → build → bump`). Khi xong, Argo CD tự phát hiện trong vòng 3 phút. Muốn nhanh hơn:

```powershell
kubectl annotate application booking-app -n argocd argocd.argoproj.io/refresh=hard --overwrite
```

```powershell
kubectl get pods -n booking-dev -w
```

Pod mới lên thì **cửa sổ 3 (port-forward app) bị đứt** — sang đó bấm `Ctrl+C` rồi chạy lại lệnh
port-forward. Sau đó gọi `/version` để xác nhận SHA mới.

Lưu ý khi viết commit message: **không được có chuỗi `[skip ci]`** ở bất kỳ đâu, kể cả phần thân —
GitLab sẽ bỏ qua cả pipeline.

---

## Trước khi tắt máy

Không bắt buộc, nhưng giúp lần bật sau sạch hơn:

1. Đóng các cửa sổ port-forward (`Ctrl+C`). URL public sẽ tắt theo cụm ở bước 2 — máy khác gọi vào sẽ
   nhận lỗi *endpoint is offline* cho tới lần bật sau.
2. Tắt cụm (dữ liệu MySQL và mọi thứ trong cụm vẫn giữ nguyên):

```powershell
minikube stop
```

3. Thoát Docker Desktop (chuột phải biểu tượng cá voi → *Quit Docker Desktop*). Runner tắt theo.

**Đừng** chạy `minikube delete` — lệnh đó xoá sạch cụm: Argo CD, Secret, database. Lúc đó phải cài lại
từ đầu theo `k8s/README.md`.

---

## Khi có sự cố

| Triệu chứng | Nguyên nhân | Cách xử lý |
|---|---|---|
| `minikube start` báo không thấy Docker | Docker Desktop chưa lên | Làm lại bước 1, chờ lâu hơn |
| `kubectl` báo `connection refused` / `Unable to connect` | Cụm chưa bật | `minikube start` |
| Pod app `ImagePullBackOff` / `ErrImagePull` | Deploy Token bị thu hồi hoặc hết hạn | Tạo token mới (read_repository + read_registry), chạy lại `setup-argocd.ps1` |
| Argo CD báo `ComparisonError`, *Unknown* | Argo CD không đọc được repo — cùng lý do trên | Như trên |
| Pod app `CrashLoopBackOff` quá 5 phút | Lỗi khi khởi động | `kubectl logs -n booking-dev deploy/booking-app --tail 50` |
| Pod app `0/1 Running` mãi, không restart | Readiness `DOWN`: app sống nhưng không nối được MySQL | Xem pod `mysql-...`; khi MySQL lên lại, app tự `1/1` mà không cần làm gì |
| Pod MySQL `Pending` | Hết dung lượng ổ C | `docker system prune -f`, rồi `kubectl delete pod -n booking-dev -l app=mysql` |
| Pipeline đứng ở *pending* | Runner tắt | `docker start gitlab-runner` |
| Job `build` báo `error during connect` | Runner thiếu cấu hình docker-in-docker | Đăng ký lại runner với `--docker-privileged --docker-volumes /certs/client` |
| Job `bump` báo `Thieu bien GITOPS_TOKEN` | Token hết hạn, hoặc biến đang bật *Protected* | Tạo token mới, cập nhật biến, tắt *Protect variable* |
| Pipeline *Skipped*, 0 job | Commit message có `[skip ci]` | Sửa message bằng commit mới, hoặc **Build → Pipelines → New pipeline** |
| Port-forward báo `address already in use` | Cửa sổ port-forward cũ vẫn mở | Đóng cửa sổ cũ, hoặc đổi số cổng bên trái (`8091:80`) |
| `git push` bị từ chối (`rejected ... fetch first`) | Bot vừa đẩy commit | `git pull --rebase origin develop` rồi push lại |
| Máy chậm, quạt kêu to | Docker Compose cũng đang chạy | Nếu không dùng: `docker compose --env-file .env.docker down` |
| URL ngrok trả `ERR_NGROK_3200` / *endpoint is offline* | Pod `ngrok` chưa lên, hoặc cụm đang tắt | Bước 3–4, rồi bước 6 |
| URL ngrok trả `502 Bad Gateway` | ngrok lên nhưng app chưa `1/1 Ready` | Chờ pod `booking-app-...` Ready (bước 4) |
| Log ngrok báo `ERR_NGROK_334` (*already online*) | Domain đang bị một ngrok khác giữ — ví dụ đang chạy `ngrok.exe` trên Windows hoặc máy khác cùng tài khoản | Tắt ngrok kia, rồi `kubectl rollout restart deploy/ngrok -n booking-dev` |
| Log ngrok báo `ERR_NGROK_121` (*agent version too old*) | ngrok yêu cầu bản mới hơn image trong `base/ngrok.yaml` | Nâng tag image `ngrok/ngrok:...` trong `base/ngrok.yaml`, commit, push |
| Log ngrok báo `authentication failed` / `ERR_NGROK_105` | Authtoken sai hoặc đã reset trên dashboard | Lấy token mới ở dashboard.ngrok.com, chạy `create-secret.ps1 -Force`, rồi restart `deploy/ngrok` |
| Pod `ngrok-...` báo `CreateContainerConfigError` | Thiếu Secret `ngrok-authtoken` (cụm mới dựng lại) | `powershell -ExecutionPolicy Bypass -File .\k8s\create-secret.ps1` |

Xem log của app bất cứ lúc nào:

```powershell
kubectl logs -n booking-dev deploy/booking-app -f
```

Giải thích vì sao từng thứ được dựng như vậy, và cách cài lại từ đầu: [`k8s/README.md`](README.md).
