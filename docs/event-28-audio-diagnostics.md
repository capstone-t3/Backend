# 사건 28: 녹음 분석 실패와 상황 화면

## 확인 범위

프론트 전달 기록: 녹음 13:55:25~13:59:48(263초), 업로드 202,
STT HTTP_502, 환경음 HTTP_503, 이후 텍스트 설명으로 상황 생성 성공.
이 기록만으로 OpenAI 장애·디코딩 실패·Python 실행 오류 중 어느 원인인지 확정할 수 없다.
202는 파일 보관·접수 성공이며 비동기 분석 성공을 의미하지 않는다.
263초는 최대 5분 범위 안이다. 정확히 5분이 아니라서 실패했다고 볼 근거는 없다.

## 백엔드 보완

Python은 전사문·키·오류 원문 없이 eventId/operation/model/errorCode만 실패 결과로 기록한다.
Java는 사건·작업·모델을 대조하고 허용된 코드만 받아 기존 failureCode 필드로 저장한다.
코드를 포함한 안전한 로그에는 사건 ID와 처리 레코드 ID만 추가한다.
기존 Python의 결과 파일이 없는 실패는 종전 HTTP_502/HTTP_503 등으로 계속 처리한다.
기존에 저장된 HTTP 코드로 과거 원인을 복구할 수는 없다.

| 실패 코드 | 의미와 점검 |
|---|---|
| STT_AUDIO_DECODE_FAILED | 업로드된 파일의 실제 오디오 트랙·헤더·형식 점검 |
| STT_DECODER_UNAVAILABLE | FFmpeg 실행 파일·권한 점검 |
| STT_DEPENDENCY_UNAVAILABLE | STT Python에 imageio-ffmpeg·webrtcvad-wheels 설치 여부 점검 |
| STT_VAD_CONFIGURATION_INVALID | STT_VAD_MODE·STT_MIN_SPEECH_MS 범위 점검 |
| OPENAI_PERMISSION_DENIED / OPENAI_AUTHENTICATION_FAILED | 서버 프로젝트의 오디오 API 권한·인증 점검 |
| OPENAI_RATE_LIMITED | 호출 제한·할당량·결제 상태 점검. 이 코드만으로 둘을 확정 구분하지 않음 |
| OPENAI_REQUEST_REJECTED | OpenAI가 입력 요청을 거절함. 실제 파일 형식·한도 점검 |
| OPENAI_CONNECTION_FAILED / OPENAI_TIMEOUT | 네트워크 연결·제한 시간 점검 |
| AI_PROCESS_START_FAILED / AI_SCRIPT_UNAVAILABLE | 실행 Python·배포 파일·작업 디렉터리 점검 |
| AI_DISABLED | 해당 분석 기능 활성화 설정 점검 |

YAMNet은 기존 MODEL_UNAVAILABLE/DEPENDENCY_UNAVAILABLE/DECODE_FAILED를 유지한다.
Java 실행 자체의 실패도 AI_PROCESS_START_FAILED 등으로 환경음 결과에 별도 보존한다.
STT·환경음 오류를 무음 또는 피드백 UNKNOWN으로 바꾸지 않는다.

## 프론트 처리 계약

- incidentAudio는 사건 녹음 처리 이력이고, situation은 현재 상황 초안이다. aiProcessing은 최신 시도다.
- 텍스트 보완 후 situation이 있으면 incidentAudio 실패 때문에 성공한 상황까지 숨기지 않는다.
- situation이 없고 처리 실패라면 로딩만 없애지 말고 ‘녹음 분석에 실패했습니다. 상황을 직접 설명하거나 재시도해 주세요’를 표시한다.
- environmentalAudio.status=FAILED는 ‘환경음 분석 불가’로 별도 표시한다. STT까지 실패했다고 추정하지 않는다.
- 기술적 실패와 insufficientInformation=true인 정상적인 정보 부족을 구분한다.

## 재현·복구

먼저 실제 배포 서버 주소·발생 날짜·시간대를 확인한다. 수정된 서버를 재배포/재시작한 후
GET /events/28에서 incidentAudio.status/stage/failureCode 및 environmentalAudio.failureCode를 확인한다.
문제를 보완한 뒤 POST /events/28/audio/retry로 보관 녹음을 재사용할 수 있다.
이는 유료 STT/LLM 호출과 새 상황 생성·확인 상태 변경을 일으킬 수 있으므로 이번 점검에서는 자동 실행하지 않았다.
기존 최초 확인·진행 중 작업·안내 생성 관련 제약은 유지한다.
이미 보호자 설명으로 생성된 상황이 있으면 이를 우선 표시하고, 녹음 재시도 후 새 상황은 다시 확인한다.

프론트 코드와 실제 배포 서버 로그를 확보하지 못했으므로 화면 수정·사건 28의 실제 복구는 완료로 표시하지 않는다.
