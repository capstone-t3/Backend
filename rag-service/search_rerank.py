import json
from pathlib import Path

import chromadb
from sentence_transformers import CrossEncoder

BASE_DIR = Path(__file__).resolve().parent

# 기존 DB 열기
client = chromadb.PersistentClient(
    path=str(BASE_DIR / "chroma_db")
)

collection = client.get_collection(
    name="who_cst_bge_m3_v1",
    embedding_function=None,
)

# 비교 실험: 저장된 37개 전체를 후보로 사용
data = collection.get(include=["documents", "metadatas"])

if not data["ids"]:
    raise ValueError("저장된 청크가 없습니다.")

print(f"후보 문단: {len(data['ids'])}개")
print("리랭킹 모델을 불러오는 중...", flush=True)

reranker = CrossEncoder(
    "BAAI/bge-reranker-v2-m3",
    device="cpu",
    max_length=1024,
)

while True:
    query = input("\n상황 입력 (종료: q): ").strip()

    if query.lower() == "q":
        break

    if not query:
        continue

    pairs = [
        [query, document]
        for document in data["documents"]
    ]

    # 문단 뒷부분이 잘리는 것을 방지
    too_long = []

    for chunk_id, pair in zip(data["ids"], pairs):
        tokens = reranker.tokenizer(
            pair[0],
            pair[1],
            truncation=False,
        )["input_ids"]

        if len(tokens) > 1024:
            too_long.append(chunk_id)

    if too_long:
        print("입력 길이 검토가 필요한 청크:", too_long)
        continue

    # 질문과 각 문단의 관련성 평가
    scores = reranker.predict(
        pairs,
        batch_size=1,
        show_progress_bar=True,
    )

    order = sorted(
        range(len(scores)),
        key=lambda index: float(scores[index]),
        reverse=True,
    )

    for rank, index in enumerate(order[:10], start=1):
        metadata = data["metadatas"][index]

        print(f"\n===== 리랭킹 결과 {rank} =====")
        print("청크 ID:", data["ids"][index])
        print("관련성 점수:", round(float(scores[index]), 4))
        print("PDF 페이지:", metadata["pdf_pages"])
        print("출처:", metadata["source_url"])
        print(data["documents"][index])

        # 필수 연결 근거도 함께 출력
        required_ids = json.loads(
            metadata.get("required_context_chunk_ids", "[]")
        )

        for required_id in required_ids:
            if required_id not in data["ids"]:
                print("[필수 근거 누락 — 안내 생성에 사용 보류]")
                continue

            context_index = data["ids"].index(required_id)

            print(f"\n[함께 읽을 근거: {required_id}]")
            print(
                "PDF 페이지:",
                data["metadatas"][context_index]["pdf_pages"],
            )
            print(data["documents"][context_index])