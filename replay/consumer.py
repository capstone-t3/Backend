import json

import redis

# Docker에서 실행 중인 Redis에 연결
client = redis.Redis(
    host="localhost",
    port=6379,
    decode_responses=True,
    socket_connect_timeout=5,
    socket_timeout=10,
)

STREAM_KEY = "sensor:stream"

# 처음 실행할 때 기존 메시지부터 읽기
last_id = "0-0"

print("Redis 연결:", client.ping())
print("센서 메시지를 기다립니다. 종료: Ctrl+C")

try:
    while True:
        # last_id 이후 메시지를 최대 10개 읽음
        # 새 메시지가 없으면 최대 5초 기다림
        streams = client.xread(
            streams={STREAM_KEY: last_id},
            count=10,
            block=5000,
        )

        for stream_name, messages in streams:
            for message_id, fields in messages:
                # Redis에 저장된 JSON 문자열을 Python 데이터로 변환
                payload = json.loads(fields["payload"])

                print(
                    f"messageId={message_id} | "
                    f"subject={payload['subjectId']} | "
                    f"sequence={payload['sequence']} | "
                    f"BVP={len(payload['bvp'])} | "
                    f"ACC={len(payload['acc'])} | "
                    f"EDA={len(payload['eda'])}"
                )

                # 다음에는 이 메시지 이후부터 읽음
                last_id = message_id

except KeyboardInterrupt:
    print("\nConsumer를 종료합니다.")

finally:
    client.close()