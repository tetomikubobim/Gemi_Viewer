# Gemi Viewer

<img src="icon.png" width="140" alt="Gemi Viewer 아이콘">

안드로이드용 만화·이미지 뷰어입니다. 책장, 파일 탐색기, 네트워크 저장소, 작가별 모아보기를 한 앱에서 씁니다.

<p>
  <img src="docs/shelf.png" width="240" alt="책장">
  <img src="docs/folder.png" width="240" alt="폴더">
  <img src="docs/viewer.png" width="240" alt="뷰어">
</p>

## 기능

- **책장**: 표지, 이어서 보기, 읽은 위치 표시. 책장에서도 탐색기처럼 이동·복사·이름 변경·삭제
- **작가별 모아보기**: `[작가] 제목`, `[서클 (작가)] 제목`, `제목_작가`, `작가 - 제목`에서 작가를 찾아 묶기. 직접 지정도 가능
- **움짤**: 앞뒤 쪽 미리 읽기, 움짤만 모아 한꺼번에 재생
- **네트워크**: WebDAV, SMB. ZIP은 전체를 받지 않고 필요한 부분만 읽기
- **뷰어**: 페이지·웹툰·양면 보기, 읽기 방향, 여백 자르기, 색상 필터, 슬라이드쇼, 볼륨 키 넘김, 북마크

- **오류 로그**: 앱이 죽거나 파일·서버를 열지 못하면 폰에 기록. `더보기 → 오류 로그`에서 확인하고 깃헙 이슈로 보내기

## 지원 형식

| 종류 | 형식 |
| --- | --- |
| 이미지 | JPG, PNG, APNG, GIF, WebP, BMP, HEIC, AVIF, TIFF, SVG, ICO, JPEG XL, DNG |
| 압축 | ZIP/CBZ, RAR/CBR, 7Z/CB7, TAR/CBT |
| 문서 | PDF, TXT, EPUB(이미지 위주) |

HEIC·DNG 이미지와 RAR, SMB는 구현되어 있지만 아직 실제 환경에서 충분히 시험하지 못했습니다.

## 오류 로그

- 로그는 폰 안에만 최근 30건을 저장합니다. 보내기를 누르면 내용이 채워진 이슈 작성 화면이 브라우저에 열리고, 직접 등록해야 올라갑니다.
- 파일 이름, 경로, 서버 주소, 계정은 저장할 때 가립니다.
- 릴리스 APK의 로그는 코드 이름이 줄어 있습니다. 같은 릴리스에 첨부한 `mapping-버전.zip`으로 되돌립니다: `retrace mapping.txt log.txt`

## 설치 조건

- 안드로이드 9 이상, 64비트 ARM(arm64-v8a)
- 폰에 있는 파일을 관리하려면 "모든 파일 접근" 권한이 필요합니다. 네트워크만 쓴다면 허용하지 않아도 됩니다.
- 서버 비밀번호는 안드로이드 키스토어로 암호화해 기기에만 저장합니다. HTTP로 연결한 WebDAV는 전송 구간이 암호화되지 않습니다.

## 빌드

JDK 17과 Android SDK 35가 필요합니다.

```sh
./gradlew assembleDebug          # 디버그 APK
./gradlew assembleRelease        # 최적화한 APK
./gradlew testDebugUnitTest      # 단위 테스트
./gradlew connectedDebugAndroidTest  # 연결한 기기에서 형식별 테스트
```

릴리스 빌드는 기본으로 디버그 키로 서명합니다. 배포할 때는 `app/build.gradle.kts`의 `signingConfig`를 전용 키로 바꾸세요.

윈도우에서 사용자 폴더 이름에 한글이 있으면 테스트 실행기가 실패할 수 있습니다. `GRADLE_USER_HOME`을 영문 경로로 지정하면 해결됩니다.
