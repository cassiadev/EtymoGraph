# EtymoGraph XR Glasses 사양 및 로드맵

이 문서는 EtymoGraph를 Android XR 안경 환경으로 확장하기 위한 타깃 정의, 모듈 구조, 단계별 구현 범위, 그리고 이후 검토할 기능(음성 검색·카메라 OCR·유선 XR 공간 UI)을 정리합니다.

## 1. 타깃 기기와 플랫폼 전략

| 구분 | A안: AI / Display Glasses *(1차 우선)* | B안: Wired XR Glasses / Headset *(향후 확장)* |
|---|---|---|
| 기기 성격 | 일상용 경량 디스플레이 안경 (스마트폰 페어링, 광학 시스루) | 유선 컴퓨트팩/단독형 풀 Android XR (Google Play 내장, 6DoF) |
| 핵심 SDK | `androidx.xr.projected` + `androidx.xr.glimmer` | `androidx.xr.compose` (`Subspace`, `SpatialPanel`, `Orbiter`) |
| 에뮬레이터 구성 | `Display Glasses` AVD (`android-36/ai-glasses`) + 호스트 폰 AVD (`Pair Glasses`) | `XR Glasses` AVD (`android-34/android-xr-preview-playstore`) |
| 핵심 UX | 폰에서 탐색 중인 어원 화면/카드를 안경에 투사 + 글랜서블 계보 HUD | 공간에 어원 지도와 상세 패널을 분리 배치하는 멀티 패널 탐색 |

### SDK 버전 정책

- **`minSdk = 30`** (Android 11): 보안·최신 플랫폼 기준을 유지하면서 `androidx.xr.projected` / `androidx.xr.glimmer` 하한(24)과 XR 에뮬레이터를 모두 지원합니다.
- **`compileSdk = 37.2`**: 최신 AGP 9.5 및 `androidx.xr.projected` / `androidx.xr.glimmer`(`1.0.0-alpha24`) 알파 빌드를 지원합니다.
- **런타임 가드**: 일반 스마트폰 사용자는 폰 앱으로 그대로 동작하고, 안경 투사(`ProjectedContext`)는 연결 상태(`isProjectedDeviceConnected`)와 플랫폼 API 조건을 확인한 뒤 실행합니다.

## 2. 모듈 구조 (AGP 9 + KMP)

AGP 9부터는 `com.android.application`과 KMP 플러그인을 같은 모듈에 둘 수 없으므로 모듈을 분리합니다.

- **`:composeApp`** (`kotlinMultiplatform` + `com.android.kotlin.multiplatform.library`)
  - `commonMain`: `model`, `data`, `graph`, `explorer`, `glasses`, `ui`, `App.kt` (웹·Android 공용)
  - `wasmJsMain`: 기존 웹 진입점 (`localStorage`, 글꼴 사전 로드) 유지
  - `commonTest`: 단위 테스트 58개 (`glasses` 포함)
- **`:androidApp`** (`com.android.application`, `minSdk = 30`, `compileSdk = 37.2`)
  - `MainActivity`: 스마트폰 진입점. 기존 `App()` 화면 + `SharedPreferences` 학습 기록 저장 + 안경 연결 상태 감지 및 `안경에 투사` 실행 버튼.
  - `ProjectedEtymoActivity`: Display Glasses 투사 진입점 (`android:requiredDisplayCategory="android.hardware.display.category.XR_PROJECTED"`, `XR_PROJECTED_LAUNCHER`). `ProjectedDisplayController`로 화면 켜짐·표시 상태(`VISUALS_ON`)를 관리하고, 폰 세션과 실시간 상태를 공유.
  - `EtymoSession`: 같은 프로세스 안의 폰·안경 Activity 간 `ExplorerState`와 학습 완료(`Set<String>`) 상태를 실시간 동기화.

## 3. 단계별 구현 계획

### Step 1: 빌드 호환 스파이크 & 현재 화면 안경 투사 *(완료)*

- `:composeApp` Android KMP 라이브러리 타깃 추가 및 `:androidApp` 모듈 분리.
- Display Glasses(`android-36/ai-glasses`) + 호스트 폰(`Pixel 10 Pro Canary`) 페어링 및 실제 투사 검증 완료.
- `450×450` 광학 시스루 렌즈에서 종이 바탕 모바일 전체 UI의 가독성·터치패드 포커스 한계를 확인하고 Step 2로 전환.

### Step 2: Display Glasses 전용 글랜서블 어원 HUD 고도화 *(초안 완료)*

- 광학 시스루(검정 `#000000` = 투명) 바탕의 **풀스크린 투명 어원 지도 HUD** + **Glimmer 상세 카드 덱** 2단계 구조.
  - 지도 화면: `GlassesMapNav` 순수 Kotlin 모델로 현대어(아래)→조상(위) 방향·같은 층 왼→오 순회, 전용 상단 바의 `[조감도/포커스]` 칩을 마지막 순회 슬롯에 통합해 화면 안에서 즉시 전환(기본값은 `포커스`).
  - 상세 카드 덱: `TitleChip` + `VerticalStack` + `ActionCard`(표제어 · `ancestryOf()` 계보 · 동계어 우선 연결 · 다음 단어 카드, `AnnotatedString` 아래 첨자 스타일 유지).
  - 입력·안전장치: 안경다리 터치패드 + 에뮬레이터 가상 D-pad(`←`/`→`/`↑`/`중앙`·`Enter`) 대응, 지도 화면 아래 스와이프 시 이전 지도 복원 또는 2회 스와이프 종료로 오종료 방지.
  - 일반 스마트폰에서는 안경이 연결된 경우에만 상단 `안경에 투사` 버튼을 표시해 일반 폰 UX를 방해하지 않음.
- `ProjectedEtymoActivity`를 별도 `taskAffinity` + `singleTask`로 분리해 폰 태스크와 충돌 방지, `removePresentationModeChangedListener`로 생명주기 정리, `:androidApp:lintDebug` 0에러·0경고 유지.
- **추후 검토(UX · 타 XR 장비 확장 전 별도 작업 선행)**:
  - Display Glasses 지도 초기 카메라를 `포커스` 대신 `전체 조감도` 기본값으로 바꿀지 여부는 실사용·데이터 규모를 더 본 뒤 결정.
  - 단어 펼치기·어원 탐색 중심으로 볼 때 **학습 완료 표시·토글 기능이 실제로 필요한지**와, 단어 체계가 대규모로 늘어났을 때의 **다음 단어/학습 큐 탐색 UX**를 별도 작업으로 먼저 정리한 뒤 다른 XR 장비(유선 Android XR, Vision Pro 등)로 확장.
  - **Glimmer 업그레이드 후 확인(`1.0.0-alpha24` 우회 제거)**: 현재 `ProjectedEtymoActivity`는 `VerticalStack`의 `notifyAutoFocus` ↔ `BringIntoView` 충돌(`MutationInterruptedException`) 때문에 `StackState.scroll(MutatePriority.PreventUserInput)`으로 500ms 보간 스크롤을 직접 구동 중. 추후 `androidx.xr.glimmer` 베타/정식 업그레이드 시 `StackState.animateScrollToItem()`이 2→3 구간 포함 전 카드에서 끊김 없이 동작하는지 재확인하고, 해결됐으면 수동 보간 우회를 제거.

### Step 3: 향후 확장 기능 (보류 사양)

아래 기능들은 Step 1~2의 투사·HUD 기반이 안정화된 뒤 별도 설계를 거쳐 도입합니다.

#### 3.1 음성 검색 및 오디오 폴백

- **음성 질의**: 안경 마이크(또는 시스템 음성 입력)로 `"father 어원"`, `"courtier"`처럼 말하면 `Lexicon.search()`로 매칭해 해당 단어 계보 카드를 즉시 투사.
- **표기 정규화**: 음성 인식 결과(영어 철자/발음 변형)와 다국어 표제어(악센트·재구형 `*`) 간 매칭 규칙 확장.
- **오디오 전용 안경 / 디스플레이 꺼짐 대응**: `ProjectedDeviceController`에서 `CAPABILITY_VISUAL_UI`가 없거나 `VISUALS_ON`이 꺼졌을 때, TTS로 핵심 뜻과 조상 계보를 짧게 읽어 주는 오디오 폴백 검토.
- **권한·프라이버시**: `RECORD_AUDIO` 권한은 음성 기능을 명시적으로 켤 때만 요청하고, 상시 녹음하지 않음.

#### 3.2 카메라 OCR (실생활 어원 렌즈)

- **하드웨어 접근**: `ProjectedContext.createProjectedDeviceContext()`를 통해 안경 내장 카메라 스트림에 접근(또는 호스트 폰 카메라 폴백).
- **단어 인식 흐름**: 사용자가 책·간판·메뉴 등의 영어 단어를 보며 트리거(탭/음성)하면 온디바이스 OCR(예: ML Kit Text Recognition)로 중앙 시야의 단어를 추출 → 표제어 정규화(복수형·활용형 원형 복원) → 어원 계보 카드 투사.
- **배터리·발열 고려**: 상시 연속 OCR 대신 사용자 트리거 기반 단발 캡처/짧은 스캔 윈도우를 기본으로 설계.
- **권한·프라이버시**: 카메라 권한 및 촬영/프레임 비저장(온디바이스 즉시 폐기) 원칙 명시.

#### 3.3 어원 데이터 확장 (음성·카메라 실사용 전제)

- 현재 표본 데이터(53단어 / 51관계)만으로는 임의의 생활 영단어 검색 시 미등록 사례가 많음.
- 향후 확장 옵션:
  1. 표본 데이터 JSON/로컬 DB 분리 및 Wiktionary 2개 이상 출처 교차 검증 데이터 확충.
  2. 미등록 단어에 대한 외부 사전 API 또는 LLM 기반 보조 설명(출처·신뢰도 표기와 CC BY-SA 4.0 라이선스 준수 필수).

#### 3.4 B안 확장: 유선 XR 안경 / 헤드셋 공간 UI

- `androidx.xr.compose`(`Subspace`, `SpatialPanel`, `Orbiter`)를 `:androidApp`에 추가해 API 34+ 풀 Android XR 기기(예: 유선 XR 안경) 대응.
- `GraphView`와 `DetailPanel`을 독립 `SpatialPanel`로 분리 배치하고, 검색·범례·도구 모음을 `Orbiter`로 띄움.
- 4개 시대 층(인도유럽 조어 → 현대어)을 깊이(Z축)로 펼치는 공간 계통도 실험.
