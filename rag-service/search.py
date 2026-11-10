import json
from pathlib import Path

import chromadb
from sentence_transformers import SentenceTransformer

BASE_DIR = Path(__file__).resolve().parent
DB_PATH = BASE_DIR / "chroma_db"
COLLECTION_NAME = "who_cst_bge_m3_v1"

# 저장할 때 사용한 것과 같은 모델
print("BGE-M3를 불러오는 중...")
model = SentenceTransformer("BAAI/bge-m3", device="cpu")

# 기존 DB와 컬렉션 열기
client = chromadb.PersistentClient(path=str(DB_PATH))
collection = client.get_collection(
    name=COLLECTION_NAME,
    embedding_function=None,
)

target = collection.get(
    ids=["WHO_CST_KO_039"],
    include=["documents", "metadatas"],
)

print("\n확인할 청크:", target["ids"])
print("저장된 본문:", target["documents"])

while True:
    query = input("\n상황 입력 (종료: q): ").strip()

    if query.lower() == "q":
        break

    if not query:
        continue

    # 입력이 모델 한도를 넘으면 잘라내지 않고 알림
    token_count = len(
        model.tokenizer(
            query,
            add_special_tokens=True,
            truncation=False,
        )["input_ids"]
    )

    if token_count > model.max_seq_length:
        print("입력이 너무 깁니다. 조금 짧게 입력해 주세요.")
        continue

    # 1. 상황 설명을 벡터로 변환
    query_vector = model.encode(
        [query],
        normalize_embeddings=True,
    )

    # 2. 가까운 청크 3개 검색
    count = collection.count()

    if count == 0:
        print("DB에 저장된 청크가 없습니다.")
        break

    results = collection.query(
        query_embeddings=query_vector.tolist(),
        n_results=min(10, count),
        include=["documents", "metadatas", "distances"],
    )

    # 3. 본문과 출처 출력
    for rank, chunk_id in enumerate(results["ids"][0], start=1):
        index = rank - 1
        text = results["documents"][0][index]
        metadata = results["metadatas"][0][index]
        distance = results["distances"][0][index]

        print(f"\n===== 검색 결과 {rank} =====")
        print(f"청크 ID: {chunk_id}")
        print(f"코사인 거리: {distance:.4f} (작을수록 가까움)")
        print(f"PDF 페이지: {metadata['pdf_pages']}")
        print(f"인쇄 페이지: {metadata['printed_pages']}")
        print(f"출처: {metadata['source_url']}")
        print(f"\n{text}")

        # 조건을 설명하는 필수 연결 청크도 함께 확인
        required_ids = json.loads(
            metadata.get("required_context_chunk_ids", "[]")
        )

        if required_ids:
            context = collection.get(
                ids=required_ids,
                include=["documents", "metadatas"],
            )

            missing_ids = set(required_ids) - set(context["ids"])

            if missing_ids:
                print(f"\n[필수 근거 누락 — 사용 보류] {missing_ids}")
                continue

            for context_id, context_text, context_meta in zip(
                context["ids"],
                context["documents"],
                context["metadatas"],
            ):
                print(f"\n[함께 읽을 근거: {context_id}]")
                print(f"PDF 페이지: {context_meta['pdf_pages']}")
                print(context_text)
