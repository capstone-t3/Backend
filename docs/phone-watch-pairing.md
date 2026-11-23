# 스마트폰·Wear OS 에뮬레이터 페어링과 앱 연결

## 구분

시스템 페어링은 Android Studio/시스템의 기기 설정 과정이다.
이번 구현은 앱이 페어링을 몰래 승인하거나 완료 상태를 추정하는 기능이 아니다.
앱에는 연결 안내·도달 가능한 워치 앱 검색·기기 선택·실제 STATUS 응답 확인을 추가했다.
연결된 기기가 없다는 사실만으로 ‘페어링되지 않음’을 단정하지 않는다. 이미 페어링된 기기가 꺼져 있거나 연결이 끊긴 경우도 있다.

## 처음 한 번 수행할 시스템 설정

1. Android Studio → Device Manager에서 스마트폰 AVD와 Wear OS AVD를 만든다.
2. 스마트폰은 Android 11/API 30 이상이며 Google Play Store가 있는 이미지를 사용한다.
3. 두 기기를 실행하고 초기 설정을 끝낸다.
4. Device Manager의 기기 메뉴(⋮) → Pair Wearable을 선택한다.
5. 상대 기기를 고르고 안내를 완료한다. 도우미가 요구하면 스마트폰에 호환되는 워치 companion 앱을 설치한다.
6. Device Manager의 페어링 표시와 View Details를 확인한다.

Google 계정·잠금 해제·시스템 승인 입력은 사용자가 수행한다. 이번 작업에서 실제 AVD 설정을 변경하지 않았다.

## 앱 설치 조건

wear와 phone-demo 앱은 같은 applicationId와 서명 인증서여야 한다.
현재 기본값은 둘 다 com.example.capstone.observer이며, 같은 빌드 환경에서 만든 debug APK 두 개를 설치한다.
namespace가 서로 다른 것은 괜찮지만 applicationId/서명은 달라지면 안 된다.
팀원의 실제 프론트 앱이 다른 패키지명·서명이라면 phone 모듈을 통합하고 워치의 applicationId·서명도 맞춰야 한다.
다른 PC에서 각각 만든 기본 debug 서명은 다를 수 있다. 시연에는 같은 환경에서 빌드한 두 APK를 사용한다.
페어링 자체가 됐더라도 앱 설치·서명·capability가 맞지 않으면 앱 검색·메시지 응답이 실패할 수 있다.

## 시연 앱의 연결 화면

1. 스마트폰의 ‘관찰 시연 연결’ 앱에서 ‘워치 연결·페어링’을 누른다.
2. ‘에뮬레이터 페어링 방법’으로 설정 절차를 확인할 수 있다.
3. ‘워치 다시 검색’을 누른다. 연결 기기 수와 capstone_audio_recorder 기능을 제공하는 워치 앱 목록을 표시한다.
4. 사용할 워치를 선택한다. 실제 STATUS RPC 응답이 올 때만 선택 결과를 저장한다.
5. 메인 화면에 연결 확인과 관찰 준비 상태를 표시한다. 연결됐다는 사실은 녹음 시작을 의미하지 않는다.
6. 워치에서 마이크·알림 권한을 허용하고 ‘관찰 준비’를 켠 뒤 스마트폰에서 관찰을 시작한다.

워치의 선택 ID를 저장하고 이후 명령마다 현재 도달 가능한 앱 목록에서 다시 확인한다.
선택 워치가 사라지면 다른 워치 한 대가 보이더라도 자동 전환하지 않는다.
워치가 여러 대면 선택을 요구한다. 관찰 중에는 다른 기기로 선택을 바꾸지 않는다.
재페어링으로 기기 ID가 바뀌었다면 기존 관찰·녹음 상태를 종료/확인한 뒤 다시 선택한다.
검색 성공만으로 마이크 권한·관찰 준비·녹음 성공을 확정하지 않는다.

이 화면은 시스템의 페어링 해제 기능이 아니다. 시스템 연결 해제·재페어링은 Android Studio/기기 companion 설정에서 수행한다.
현재 스마트폰 시연 앱에 구현했으며 외부 실제 프론트 앱 소스까지 수정한 것은 아니다.

## 코드와 검증

- phone/WatchDiscovery: NodeClient·CapabilityClient 조회, 명시적 기기 선택 정책.
- phone/WatchController.findWatch: 저장된 기기 연결 재확인.
- phone-demo/WatchConnectionActivity: 안내·검색·선택·STATUS 확인.
- phone-demo/DemoActivity: 연결 대상 저장과 기존 시작/종료 기능 연결.

테스트는 단일·다중 워치 선택, 기존 선택 유지, 연결 끊김 시 임의 대체 차단, 빈 목록을 검증한다.
실제 페어링·Google Play services·에뮬레이터 메시지 왕복은 설치 후 별도 검증해야 한다.
선택 정책 테스트 5개와 기존 전달 테스트 4개, 총 9개가 통과했다.
스마트폰·워치 APK 빌드와 스마트폰 lintDebug(오류 0개)를 확인했다.

공식 문서:
- https://developer.android.com/training/wearables/get-started/connect-phone
- https://developer.android.com/training/wearables/data/overview
