# Triển khai lên Kubernetes với Argo CD

Vòng CI/CD theo kiểu GitOps: **Git là nguồn sự thật duy nhất**. GitLab CI không hề gọi
`kubectl` — nó chỉ build image và sửa một dòng trong `k8s/`. Argo CD chạy *bên trong* cụm, tự kéo
Git về và làm cho cụm khớp với Git.

Đó không phải chi tiết vụn vặt: cụm minikube nằm trên máy cá nhân, không có địa chỉ công khai, nên
GitLab có muốn đẩy vào cũng không với tới được. Kéo thay vì đẩy là cách duy nhất chạy được ở đây —
và cũng là cách các cụm thật làm, vì không phải mở cổng quản trị cụm ra Internet.

```
push develop
   │
   ├─ job test   ./mvnw test            (213 test, hỏng thì dừng tại đây)
   ├─ job build  docker build + push    registry.gitlab.com/<nhóm>/booking_app:<sha>
   └─ job bump   kustomize edit set image → commit "[skip ci]"
                                   │
                                   ▼
                        Argo CD thấy Git đổi
                                   │
                                   ▼
                     kubectl apply vào namespace booking-dev
```

## Có gì trong thư mục này

| File | Việc nó làm |
|---|---|
| `base/mysql.yaml` | MySQL 8.4, một bản chạy, dữ liệu trên PVC 4Gi |
| `base/app.yaml` | Deployment backend, Service, PVC uploads, ConfigMap, Ingress |
| `base/kustomization.yaml` | Gộp hai file trên |
| `overlays/dev/kustomization.yaml` | Namespace `booking-dev` + **khối `images` mà CI sửa** |
| `argocd-application.yaml` | Mẫu Application cho Argo CD — có chỗ giữ, không apply trực tiếp |
| `create-secret.ps1` | Tạo Secret của app trong cụm từ `.env` — chạy tay, không qua Git |
| `setup-argocd.ps1` | Hỏi Deploy Token, cấp quyền đọc repo + kéo image, apply Application |
| `../.gitlab-ci.yml` | Pipeline 3 job: test, build, bump |

## Vì sao khoá bí mật không nằm trong Git

Argo CD đồng bộ *mọi thứ* trong `k8s/`. Nếu để khoá JWT và khoá Gemini ở đó thì chúng nằm trong
lịch sử Git vĩnh viễn. Nên `booking-app-secrets` được tạo tay bằng `create-secret.ps1`, và các
manifest chỉ tham chiếu tới tên Secret.

Cách làm đúng chuẩn cho hệ thống thật là [Sealed Secrets](https://github.com/bitnami-labs/sealed-secrets)
hoặc SOPS: mã hoá khoá bằng khoá công khai của cụm rồi mới commit, chỉ cụm giải mã được. Với đồ án
thì tạo tay đủ dùng và thành thật hơn là commit khoá ra repo.

## Cài lần đầu

Yêu cầu: Docker Desktop đang chạy, `minikube`, `kubectl`, và `.env` đã điền.

```powershell
# 1. Dựng cụm
minikube start --driver=docker --cpus=4 --memory=6144 --disk-size=16g --addons=ingress

# 2. Cài Argo CD (server-side apply, vì CRD applicationsets vượt giới hạn annotation)
kubectl create namespace argocd
kubectl apply -n argocd --server-side=true --force-conflicts -f https://raw.githubusercontent.com/argoproj/argo-cd/stable/manifests/install.yaml

# 3. Tạo Secret của app từ .env
powershell -ExecutionPolicy Bypass -File .\k8s\create-secret.ps1

# 4. Sau khi pipeline GitLab chạy xanh lần đầu (xem mục dưới):
powershell -ExecutionPolicy Bypass -File .\k8s\setup-argocd.ps1 -Project <nhom>/booking_app
```

### Hai token, hai việc khác nhau

| | Dùng ở đâu | Quyền | Tạo ở |
|---|---|---|---|
| **Deploy Token** | Trong cụm: Argo CD đọc repo, minikube kéo image | `read_repository`, `read_registry` | Project → Settings → Repository → Deploy tokens |
| **`GITOPS_TOKEN`** | Trong job `bump` của CI: commit tag mới ngược vào repo | `write_repository` | Avatar → Edit profile → Access tokens (Personal) |

Tách hai token là có chủ đích: thứ nằm trong cụm chỉ được **đọc**. Cụm bị lộ thì kẻ xấu đọc được
code, nhưng không sửa được manifest để tự triển khai image của họ.

Vì sao `GITOPS_TOKEN` không dùng `CI_JOB_TOKEN` có sẵn: token của job GitLab mặc định không được
push vào repo. Nếu gói GitLab của bạn có *Project Access Token* thì dùng nó thay Personal Access Token
(gắn với project chứ không với tài khoản), quyền `write_repository`, role Developer.

Biến `GITOPS_TOKEN` trong Settings → CI/CD → Variables: **Masked** bật, **Protected** tắt. Biến
protected chỉ được đưa vào pipeline của nhánh protected, mà `develop` mặc định không protected —
bật lên thì job `bump` sẽ báo thiếu token.

### Vì sao image phải có `imagePullSecret`

Container Registry của GitLab đi theo chế độ hiển thị của project, không bật public riêng được.
Project private thì image private, nên `base/app.yaml` khai báo `imagePullSecrets: gitlab-registry`
và `setup-argocd.ps1` tạo Secret đó từ Deploy Token.

## Mở ứng dụng

Ingress cấp host `booking.local`, nhưng máy bạn chưa biết tên đó trỏ đi đâu. Thêm vào
`C:\Windows\System32\drivers\etc\hosts` (cần quyền Administrator):

```
<IP cua minikube>  booking.local
```

Lấy IP bằng `minikube ip`. Trên Windows với driver Docker, IP đó nằm trong mạng nội bộ của Docker
nên trình duyệt không tới thẳng được — chạy thêm `minikube tunnel` trong một cửa sổ PowerShell có
quyền Administrator và để nguyên đó, lúc này dùng `127.0.0.1 booking.local` trong `hosts`.

### URL public (máy khác gọi được)

Pod `ngrok` (`base/ngrok.yaml`) đưa Service `booking-app` ra Internet tại domain cố định miễn phí
của tài khoản ngrok:

```
https://cymbiform-dotty-unabsorbable.ngrok-free.dev/booking-app/api/v1
```

`APP_PUBLIC_URL` và `VNPAY_RETURN_URL` trong `base/app.yaml` trỏ về domain này; đổi domain thì sửa cả
ba chỗ. Pod cần Secret `ngrok-authtoken`, tạo ngoài Git một lần cho mỗi cluster:

```powershell
kubectl -n booking-dev create secret generic ngrok-authtoken --from-literal=NGROK_AUTHTOKEN=<authtoken>
```

Authtoken lấy ở dashboard.ngrok.com, hoặc trong `%LOCALAPPDATA%\ngrok\ngrok.yml`. Đường này không đi
qua Ingress nên không cần `hosts` hay `minikube tunnel`, chỉ cần minikube đang chạy.

#### Ngrok đang TẮT — ba việc trước khi bật lại

`base/ngrok.yaml` đang để `replicas: 0`. Khi rà soát lúc tunnel mở, đã tìm thấy hai lỗ cho phép đăng nhập
vào **bất kỳ tài khoản nào** từ Internet:

| Lỗ | Kiểm chứng thế nào | Hậu quả |
|---|---|---|
| 9/14 tài khoản dùng mật khẩu có trong repo hoặc phổ biến — gồm admin `admin123`/`admin123` và cả 4 quản lý cơ sở | So bcrypt hash trong DB với danh sách mật khẩu đó, offline, không đăng nhập thử | Đoán vài lần là vào |
| `JWT_SIGNER_KEY` của cụm chính là khoá mặc định từng nằm trong `docker-compose.yml` | So SHA-256, không in khoá | Tự ký token cho mọi tài khoản, **không cần mật khẩu** — đổi mật khẩu không chặn được |

Code đã chặn cả hai cho lần cài mới (admin không còn mật khẩu viết cứng, compose bắt buộc tự đặt khoá) và
ghi `ERROR` mỗi lần khởi động cho tới khi xử lý xong, nhưng **dữ liệu và khoá đang có trong cụm phải tự đổi**:

1. **Đổi mật khẩu** ít nhất `admin123`, `manage11`, `manage21`, `manage31`, `manage41`, `hotel1` (và hai tài
   khoản `*_flow_*` của bộ Postman, hoặc xoá chúng). Mỗi tài khoản tự đổi của mình — admin không đổi hộ được.
2. **Xoay khoá JWT**: sinh khoá mới, thay dòng `JWT_SIGNER_KEY=` trong `.env`, nạp lại vào cụm và khởi động lại
   app. Mọi người đang đăng nhập sẽ phải đăng nhập lại — đó chính là điều muốn: token ký bằng khoá cũ hết hiệu
   lực.

   ```powershell
   $b = New-Object byte[] 64; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
   ```

   Lệnh trên in ra một chuỗi 88 ký tự (64 byte ngẫu nhiên). Dán vào sau `JWT_SIGNER_KEY=` trong `.env`.

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\k8s\create-secret.ps1 -Force
   ```

   ```powershell
   kubectl rollout restart deployment/booking-app -n booking-dev
   ```

3. Kiểm tra log khởi động **không còn** hai dòng `still uses a well-known password` và
   `JWT_SIGNER_KEY is a key that has been published`, rồi mới đặt `replicas: 1` trong `base/ngrok.yaml` và push.

   ```powershell
   kubectl logs -n booking-dev deploy/booking-app | Select-String "well-known password|has been published"
   ```

Cách nhanh hơn khi chỉ muốn thử:

```powershell
kubectl port-forward -n booking-dev svc/booking-app 8090:80
curl http://localhost:8090/booking-app/api/v1/ai/status
```

## Giao diện Argo CD

```powershell
kubectl port-forward -n argocd svc/argocd-server 8081:443
```

Mở <https://localhost:8081> (bỏ qua cảnh báo chứng chỉ tự ký). Tài khoản `admin`, mật khẩu:

```powershell
kubectl get secret argocd-initial-admin-secret -n argocd -o jsonpath='{.data.password}' | ForEach-Object { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($_)) }
```

Đổi mật khẩu ngay sau lần đăng nhập đầu, rồi xoá Secret đó:
`kubectl delete secret argocd-initial-admin-secret -n argocd`.

## Vì sao từng lựa chọn lại như vậy

**Tag theo SHA, không dùng `latest`.** Argo CD so Git với cụm. Một tag đổi nội dung ngầm thì Git
không đổi, Argo CD tưởng đã đồng bộ và không làm gì — image mới không bao giờ được triển khai.

**`replicas: 1` cho backend.** `ChatSessionRegistry` giữ WebSocket trong bộ nhớ tiến trình và
`AiRateLimiter` đếm lượt gọi AI cũng trong bộ nhớ. Hai bản chạy song song thì bản A không biết khách
đang online ở bản B (đẩy thông báo thừa) và hạn mức AI bị nhân đôi. Muốn tăng replicas phải chuyển
hai thứ đó sang Redis trước.

**`strategy: Recreate`.** Cả hai PVC đều là `ReadWriteOnce`. RollingUpdate dựng pod mới trước khi
pod cũ chết, hai pod cùng xin một PVC — pod mới kẹt `Pending` vĩnh viễn.

**Ba probe, hai endpoint.** Spring Boot Actuator trả lời hai câu hỏi khác nhau:

| Probe | Endpoint | Kiểm tra DB? | Hỏng thì Kubernetes làm gì |
|---|---|---|---|
| `startupProbe` | `/actuator/health/liveness` | không | Cho app tối đa 5 phút để lên (Spring + Hibernate mất 60–90 giây) |
| `livenessProbe` | `/actuator/health/liveness` | **không** | Giết pod, tạo pod mới |
| `readinessProbe` | `/actuator/health/readiness` | **có** | Gỡ pod khỏi Service, **không** giết |

Liveness cố ý không phụ thuộc database: MySQL chết mà liveness hỏng thì kubelet giết app, mà giết app
không chữa được MySQL — chỉ sinh ra một vòng khởi động lại vô ích. Readiness thì phải kiểm tra DB, để
không dồn request vào một pod chắc chắn trả 500.

Đã kiểm chứng bằng cách tắt MySQL giữa chừng: liveness `200 UP`, readiness `503 DOWN`, `GET /hotels`
trả 500; bật MySQL lại thì readiness tự về `UP` sau ~3 giây, không cần khởi động lại app. Trước đây cả ba
probe gọi `/ai/status` — endpoint không hề chạm vào database — nên MySQL chết mà pod vẫn *Ready* và Argo
CD vẫn *Healthy*.

`spring.datasource.hikari.connection-timeout` hạ từ 30 giây mặc định xuống 5 giây: trước đó readiness mất
30,1 giây mới trả `DOWN` (và người dùng thật cũng chờ 30 giây mới nhận lỗi), giờ 5,1 giây.

**`[skip ci]` và `-o ci.skip`.** Job `bump` tự commit vào `k8s/`. Không chặn thì commit đó kích hoạt
lại pipeline, build lại, commit lại — vòng lặp vô tận. Có hai lớp chặn: `[skip ci]` trong thông điệp
commit và push option `ci.skip`.

**`resource_group: bump-develop`.** Hai lần push sát nhau sinh hai job `bump` cùng sửa một khối
`images`. Chạy song song thì lần sau rebase vào lần trước và xung đột. `resource_group` xếp hàng chúng.

**Tên image giả `booking-app-image`.** Manifest không ghi tên registry; job `bump` điền cả `newName`
lẫn `newTag` từ `CI_REGISTRY_IMAGE` của GitLab. Đổi nhóm hay đổi tên project không phải sửa `k8s/`.

## Lệnh hay dùng

```powershell
kubectl get pods -n booking-dev
kubectl logs -n booking-dev deploy/booking-app -f
kubectl describe pod -n booking-dev -l app=booking-app
minikube stop          # tắt cụm, giữ nguyên dữ liệu
minikube delete        # xoá sạch cụm, mất cả PVC
```
