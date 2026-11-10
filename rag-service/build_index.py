import json
from pathlib import Path

import chromadb
from sentence_transformers import SentenceTransformer

BASE_DIR = Path(__file__).resolve().parent
DATA_PATH = BASE_DIR / "data" / "chunks_bilingual.jsonl"
DB_PATH = BASE_DIR / "chroma_db"
COLLECTION_NAME = "who_cst_bge_m3_v1"

# 1. 청크 파일 읽기
with DATA_PATH.open(encoding="utf-8-sig") as file:
    all_chunks = [
        json.loads(line)
        for line in file
        if line.strip()
    ]

# 2. 검토 보류 청크 제외
chunks = [
    chunk
    for chunk in all_chunks
    if chunk["translation_status"] == "translation_draft"
]

if not chunks:
    raise ValueError("저장할 청크가 없습니다.")

ids = [chunk["chunk_id"] for chunk in chunks]

if len(ids) != len(set(ids)):
    raise ValueError("중복된 청크 ID가 있습니다.")

# 필수로 함께 읽어야 하는 청크도 포함되어 있는지 확인
for chunk in chunks:
    for required_id in chunk.get("required_context_chunk_ids", []):
        if required_id not in ids:
            raise ValueError(
                f"{chunk['chunk_id']}: 필수 근거 {required_id}가 없습니다."
            )

texts = [chunk["translation_ko"] for chunk in chunks]

print(f"전체 청크: {len(all_chunks)}개")
print(f"임베딩 대상: {len(chunks)}개")

# 3. BGE-M3 불러오기
model = SentenceTransformer("BAAI/bge-m3", device="cpu")

# 긴 본문이 조용히 잘리지 않도록 검사
for chunk, text in zip(chunks, texts):
    token_count = len(
        model.tokenizer(
            text,
            add_special_tokens=True,
            truncation=False,
        )["input_ids"]
    )

    if token_count > model.max_seq_length:
        raise ValueError(
            f"{chunk['chunk_id']}: {token_count}토큰으로 "
            f"모델 한도 {model.max_seq_length}를 초과합니다."
        )

# 4. 한국어 본문을 벡터로 변환
vectors = model.encode(
    texts,
    batch_size=2,
    normalize_embeddings=True,
    show_progress_bar=True,
)

# 5. 디스크에 유지되는 ChromaDB 열기
client = chromadb.PersistentClient(path=str(DB_PATH))

collection = client.get_or_create_collection(
    name=COLLECTION_NAME,
    embedding_function=None,
    configuration={"hnsw": {"space": "cosine"}},
)

# Chroma 메타데이터에 목록은 JSON 문자열로 저장
metadatas = [
    {
        "source_title": chunk["source_title"],
        "source_url": chunk["source_url"],
        "pdf_pages": json.dumps(chunk["pdf_pages"]),
        "printed_pages": json.dumps(chunk["printed_pages"]),
        "original_text_en": chunk["original_text_en"],
        "translation_status": chunk["translation_status"],
        "review_notes": json.dumps(
            chunk.get("review_notes", []),
            ensure_ascii=False,
        ),
        "required_context_chunk_ids": json.dumps(
            chunk.get("required_context_chunk_ids", []),
        ),
        "embedding_model": "BAAI/bge-m3",
        "production_ready": False,
    }
    for chunk in chunks
]

# 6. 저장: 같은 ID로 다시 실행하면 해당 데이터를 갱신
collection.upsert(
    ids=ids,
    documents=texts,
    embeddings=vectors.tolist(),
    metadatas=metadatas,
)

print(f"저장 완료: {collection.count()}개")
print(f"DB 위치: {DB_PATH}")