# 비밀메모 (SecretMemo) v1.1.0

광고·분석·추적 없이 이 휴대폰 안에서만 AES-256-GCM으로 암호화해 저장하는 오프라인 비밀 메모장입니다.
텍스트 메모 + 사진 첨부 + 사진 설명(캡션)을 지원하고, 메모마다 개별 비밀번호를 걸거나
PIN(4~6자리)·지문/얼굴 인식으로 잠금을 풉니다.

- 앱 이름: **비밀메모** (한국어) · **SecretMemo** (English) · **秘密メモ** (日本語)
- 패키지: `com.jihoon.safememo` · 버전: `1.1.0` (versionCode 2) · minSdk 33 · targetSdk 35
- 다운로드: [`releases/SecretMemo-v1.1.0.apk`](releases/SecretMemo-v1.1.0.apk)
- 직접 링크: https://github.com/reachman08/SafeMemo/raw/main/releases/SecretMemo-v1.1.0.apk
- 업데이트 정보: [`releases/update.json`](releases/update.json)
- 앱 아이콘: 노트 + 펜 + 자물쇠/열쇠 (`mipmap-anydpi-v26` 적응형 + `mipmap-*` PNG)

## 설치 (Galaxy S25 Ultra)

1. 위 APK 링크를 휴대폰 브라우저나 채팅에서 열어 내려받습니다.
2. 내려받은 APK를 눌러 설치합니다. "출처를 알 수 없는 앱" 안내가 나오면 이 앱(브라우저/파일 앱)에 대해
   **허용**을 한 번 켜면 됩니다.
3. v1.0.0에서 업데이트하는 경우: **그대로 덮어쓰기 설치**하면 메모·사진·PIN이 모두 유지됩니다.
4. v1.1.0은 **앱 시작 시 전체 잠금**이 기본 꺼짐이라 일반 메모는 바로 열립니다.
   앱 전체 잠금·앱 기본 PIN은 설정 → 보안에서 언제든 다시 켜거나 만들 수 있습니다.
5. 처음 설치한 경우: 비밀 메모나 앱 전체 잠금을 켤 때 **앱 기본 PIN(4~6자리)**을 만들게 안내합니다.
6. 설정에서 지문·얼굴 인식 잠금 해제를 켜고 끌 수 있습니다.

> 이 APK는 아래 "서명"에 적힌 로컬 디버그 키스토어로 서명되었습니다.
> 앞으로 같은 키스토어로 서명된 업데이트는 지우고 다시 설치하지 않고 덮어쓰기 설치되어
> 암호화된 메모가 그대로 유지됩니다.

## 주요 기능

- 🔒 **앱 기본 PIN(4~6자리)** — PIN 원문은 저장하지 않고 무작위 salt + PBKDF2-HMAC-SHA256(120,000회) 해시만 저장
- ⚙ **앱 시작 시 전체 잠금** (설정, v1.1.0 기본 꺼짐) — 켜면 앱을 열 때마다 PIN/지문으로 먼저 잠금을 풉니다.
  끄면 일반 메모는 바로 열리고, **잠긴 메모만 열 때 확인**합니다.
- 🔑 **메모별 개별 비밀번호** (v1.1.0) — 편집 화면의 `🔑 이 메모 개별 비밀번호` 행에서
  메모마다 따로 비밀번호(4자 이상, 숫자 아니어도 됨) + 선택 힌트를 설정·변경·해제합니다.
  (원문이 아닌 salt + PBKDF2 해시만 메모와 함께 AES-256-GCM 암호문 안에 저장, 변경·해제 전 현재 비밀번호·앱 기본 PIN·지문으로 확인)
- 🔓 **빠른 확인 · 간소화된 잠금 해제** (v1.1.0)
  - 목록 왼쪽 위 `🔓 빠른 확인` 알약 버튼: 한 번 누르면 지문/얼굴 → 없으면 앱 기본 PIN으로 확인해 **10분간** 잠긴 메모를 바로 엶
  - 10분 동안은 `🔒 지금 잠그기` 버튼으로 바뀌며, 누르면 즉시 해제. 앱을 나가거나 화면이 꺼지거나 10분이 지나면 자동 해제
  - 잠긴 메모를 열 때: `👆 지문으로 바로 열기` 큰 버튼(켜져 있으면 자동으로 지문 창) · 비밀번호 입력란 옆 `👁` 보기/숨기기 · `앱 기본 PIN으로 열기` 대비책 · `⏱ 10분간 해제 유지` 칩
- 👆 **지문/얼굴 인식 잠금 해제** (선택) — PIN으로 언제든 대체 가능
- ⏱ **자동 잠금** — 앱 전체 잠금이 켜져 있으면 백그라운드 전환 시 즉시 잠금,
  꺼져 있어도 잠긴 메모의 편집 화면은 앱을 떠나면 닫히고 10분 빠른 확인은 해제됨
  (포토 피커·파일 선택·시스템 설치기·공유 창 등 외부 화면을 여는 동안에는 `skipAutoLock` 표시로 잠금을 잠시 건너뜀)
- 🚫 **화면 캡처 차단** — `FLAG_SECURE`로 스크린샷과 최근 앱 미리보기에서 내용이 가려짐
- 📝 **메모** — 제목(굵게) + 본문(보통 글씨) · 핀 고정(📌) · 검색 · `#태그` 필터 · 삭제 확인
- 📅 **날짜 저장** — 만든 날/저장일을 `YYYY-MM-DD HH:mm` 형식으로 카드와 편집 화면에 표시
- 🔐 **비밀 메모** — 메모별 "비밀 메모" 스위치를 켜면 목록에서 본문·썸네일·태그·사진 설명을 모두 숨기고
  제목과 🔒, 저장 날짜만 표시 (편집 화면에서는 잠금을 푼 상태에서 전체 내용이 보임)
  — 개별 비밀번호가 있는 메모는 🔑 아이콘으로 표시되고, 두 경우 모두 열 때 잠금 해제가 필요합니다
- 🖼 **사진 첨부** — Android 포토 피커(권한 없음)로 여러 장 선택, 편집 화면 안에 사진과 **설명 입력란**이 인라인 표시,
  전체 화면 **핀치 줌 뷰어** + 사진 설명 표시
  - 선택한 사진은 긴 변 2560px 이하 JPEG로 다시 인코딩(EXIF/GPS 제거)한 뒤 AES-256-GCM으로 암호화 저장
  - 복호화한 사진은 메모리에서만 보며 갤러리/공용 저장소에 복사하지 않음
- 🌐 **언어팩** — 한국어(기본) · English · 日本語 · 시스템 기본. 설정 → 언어에서 즉시 변경
- 🎨 **다크/라이트** 고대비 테마 · **왼손잡이 배치**(+ 새 메모, 저장 버튼이 왼쪽 아래)
- ☁️ **암호화 백업 / 복원**
  - **구글 드라이브 / 파일에 암호화 백업** — 시스템 파일 창(`ACTION_CREATE_DOCUMENT`)에서 왼쪽 위 메뉴(≡)로
    Google 드라이브를 고르면 그대로 저장됩니다.
  - **구글 드라이브 / 파일에서 불러오기** — `ACTION_OPEN_DOCUMENT`로 같은 파일을 불러와 복원합니다.
  - **암호화 백업 공유 (BeeFiles 등)** — 같은 암호화 파일을 만들어 시스템 공유 창(`ACTION_SEND`)으로
    BeeFiles(BeeStation), Google Drive 등 원하는 앱으로 바로 보낼 수 있습니다.
  - 파일 이름: `secretmemo-backup-YYYYMMDD.safememo` · MIME `application/octet-stream`
  - 백업 파일은 사용자가 정한 **백업 비밀번호**(8자 이상)로 PBKDF2-HMAC-SHA256(210,000회) + AES-256-GCM 암호화되며,
    메모(제목·본문·태그·고정·비밀 메모·만든 날·저장일)와 사진 원본·설명이 모두 들어갑니다.
  - Android Keystore 키는 휴대폰을 떠날 수 없어, 새 휴대폰 복원에는 이 백업 비밀번호가 필요합니다.
  - 구글 드라이브 OAuth/Drive API를 앱에 넣지 않았기 때문에 추가 구글 계정 권한(로그인) 요청이 전혀 없습니다.
    (드라이브 접근은 안드로이드 기본 파일 창을 통해서만 사용자가 직접 고릅니다.)
- 🔄 **GitHub 수동 업데이트** — 설정 → "GitHub 업데이트 확인"을 눌렀을 때만 GitHub에 접속합니다.

## 권한 (AndroidManifest.xml 전체 목록)

| 권한 | 용도 |
|---|---|
| `android.permission.INTERNET` | **오직** 설정 화면에서 사용자가 직접 누르는 "GitHub 업데이트 확인"(`releases/update.json` 조회)과 업데이트 APK 다운로드에만 사용. 앱 시작 시 자동 네트워크 접속 없음. 메모·태그·PIN·사진은 어디에도 전송하지 않음. 광고·분석·추적 SDK 없음 |
| `android.permission.REQUEST_INSTALL_PACKAGES` | 내려받은 업데이트 APK를 시스템 설치기로 넘기는 용도 |
| `android.permission.USE_BIOMETRIC` | (AndroidX Biometric 라이브러리가 선언) 지문/얼굴 인식 잠금 해제 |
| `android.permission.USE_FINGERPRINT` | (AndroidX Biometric 라이브러리가 선언) 구형 지문 API 호환용 |

저장소·사진·연락처 권한은 요청하지 않습니다. 사진은 시스템 포토 피커, 백업은 SAF 파일 창, 공유는 `FileProvider`로만 다룹니다.
`android:allowBackup="false"` + `data_extraction_rules`로 체계적으로 클라우드 백업/기기 이전에서 제외합니다.

## 보안 구조

- **마스터 키**: Android Keystore `safememo_master_key_v1` (AES-256-GCM, 랜덤 IV 필수). 키는 휴대폰 밖으로 나가지 않음
- **메모 파일**: `files/vault/memos/<id>.enc` — 메모 직렬화(제목·본문·태그·고정·비밀 메모·만든 시각·저장 시각·사진 메타 `{id, fileName, caption}` + v1.1.0 잠금 메타 `lockSalt·lockHash·lockIterations·lockHint`)를 AES-256-GCM 암호화. AAD=`memo:<id>`
  - 형식 매직: v1.1.0 `SMEMO2` / `SMEMOAR2` — v1.0.0 `SMEMO1` / `SMEMOAR1`(잠금 필드 없음)도 그대로 읽음
- **개별 메모 비밀번호**: `PBKDF2WithHmacSHA256`, 16바이트 무작위 salt, 120,000회 → 32바이트 해시(Base64)만 저장. 보기/숨기기 `👁` 입력란, 최대 64자, 힌트는 빈 문자열 대신 null
- **빠른 확인 세션**: 메모리에서만 유지되는 만료 시각(10분). 화면을 떠나기·지금 잠그기·만료 시 즉시 해제(디스크에 저장하지 않음)
- **사진 파일**: `files/vault/photos/<id>.enc` — 사진 바이트를 AES-256-GCM 암호화. AAD=`photo:<id>` (파일 바꿔치기 거부)
- **PIN**: `PBKDF2WithHmacSHA256`, 16바이트 무작위 salt, 120,000회 → 32바이트 해시만 저장. 5회 실패 시 15초 잠금
- **백업(.safememo)**: `SFMBK1` 매직 + 버전 + 반복 횟수 + salt(16) + nonce(12) + AES-256-GCM 암호문.
  헤더 전체를 AAD로 묶어 변조 탐지, 비밀번호 오류/변조 시 복호화 거부
- **업데이트 보안** (`core/UpdateSecurity.kt`):
  - 정보 조회는 `https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json` 한 주소만 허용
  - APK 주소는 `https://` + 호스트 `github.com` 또는 `raw.githubusercontent.com` + 경로 `/reachman08/SafeMemo/`만 허용
    (userinfo·비표준 포트·`..`·다른 저장소 차단)
  - 리다이렉트 후 최종 호스트도 허용 목록(`github.com`, `raw.githubusercontent.com`, `objects.githubusercontent.com`)만 허용
  - `update.json`의 SHA-256과 내려받은 APK 해시 대조(있을 때)
  - 설치 화면은 자체 최소 `FileProvider`(`content://com.jihoon.safememo.fileprovider/apk/update.apk`, 읽기 전용)로 전달

## 서명

- 키스토어: 로컬 디버그 키스토어(`~/.android/debug.keystore`, Dynamic-Android와 동일)
- 인증서 SHA-256: `c9d343f03c6e3cedc580acb1ea4761026368fd5eb97e4aa7f78268c9e80313ca`
- 앞으로 릴리스 APK도 **같은 키스토어**로 서명해야 이전 버전 위에 덮어쓰기 설치되며 암호화된 메모가 유지됩니다.
  (GitHub Actions에서 만든 APK는 다른 키로 서명되므로 releases/ 폴더의 로컬 빌드 APK만 제공합니다)

## 빌드 · 테스트

```bash
export JAVA_HOME=/workspace/.toolchain/jdk
export ANDROID_HOME=/workspace/.toolchain/sdk
export GRADLE_USER_HOME=/workspace/.toolchain/gradle-home
/workspace/.toolchain/gradle-8.10.2/bin/gradle testDebugUnitTest assembleDebug lintDebug
```

- 단위 테스트 **84개** (JVM): AES-256-GCM 왕복/잘못된 키/변조·IV·태그·AAD 거부, PIN 해시/검증,
  백업 비밀번호 아카이브 왕복/변조 거부, 메모·사진 설명(캡션)·비밀 메모·시각 직렬화 왕복, 업데이트 URL 검증,
  v1.1.0 개별 메모 잠금(해시/검증/힌트 정규화·salt), 10분 빠른 확인 세션 만료/남은 분,
  잠금 필드 직렬화 왕복 + v1.0.0 옛 형식(`SMEMO1`/`SMEMOAR1`) 하위 호환
- 소스: `app/src/main/java/com/jihoon/safememo/` (UI·저장소·업데이트), `.../core/` (순수 Kotlin 암호화/백업/잠금 로직)
- 문자열 리소스: `values`(한국어 기본) · `values-ko` · `values-en` · `values-ja` — 키 233개 동일 (v1.1.0 신규 62개 포함)

## 이번 빌드에서 실기기로 아직 확인하지 못한 부분

- Galaxy S25 Ultra에서의 실제 지문/얼굴 인식 프롬프트 동작
- 화면 캡처 차단(`FLAG_SECURE`)이 실제 기기 스크린샷/최근 앱 화면에서 가려지는지
- 시스템 포토 피커(삼성/구글) 다중 선택, SAF의 Google 드라이브/BeeFiles 항목, 공유 창으로 BeeFiles 전송
- 인앱 업데이트 다운로드·설치 권한 안내·덮어쓰기 설치 흐름

## 버전 기록

- **v1.1.0** (versionCode 2) — 사용자 요청: ① 메모마다 개별 비밀번호 설정 ② 암호 확인 간소화(빠른 확인 알약 버튼,
  10분 해제 유지, 지문 바로 열기, 비밀번호 보기/숨기기, 앱 기본 PIN 대체 열기) ③ 앱 시작 시 전체 잠금 설정(기본 꺼짐)
  ④ 새 앱 아이콘(노트 + 펜 + 자물쇠/열쇠). v1.0.0 데이터·백업과 그대로 호환되며 같은 키로 서명해 덮어쓰기 업데이트 시 메모 보존
- **v1.0.0** (versionCode 1) — 첫 릴리스: PIN/생체 잠금, AES-256-GCM 메모·사진 암호화, 사진 설명,
  비밀 메모, 날짜 표시, 태그·검색·고정, 한국어/English/日本語 언어팩, Google 드라이브·BeeFiles 암호화 백업/복원,
  GitHub 수동 업데이트
