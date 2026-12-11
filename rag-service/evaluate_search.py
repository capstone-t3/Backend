import csv
import json
import time
from pathlib import Path

import chromadb
from sentence_transformers import SentenceTransformer, CrossEncoder

BASE_DIR = Path(__file__).resolve().parent

TEST_CASES = [
    {
        "id": "transition",
        "query": "아이가 놀이를 끝내고 다른 활동으로 넘어가려고 하면 울어요.",
        "target_ids": ["WHO_CST_KO_039"],
    },
    {
        "id": "communication_observation",
        "query": "아이가 말로 원하는 것을 표현하기 어려워해요.",
        "target_ids": [
            "WHO_CST_KO_015",
            "WHO_CST_KO_019",
        ],
    },
    {
        "id": "communication_support",
        "query": "아이가 말로 원하는 것을 표현하기 어려워해요. 보호자가 어떻게 도와주면 좋을까요?",
        "target_ids": [
            "WHO_CST_KO_020",
            "WHO_CST_KO_027",
        ],
    },
    {
        "id": "handwashing",
        "query": "아이에게 손 씻기를 가르치는데 한꺼번에 하기는 어려워해요.",
        "target_ids": ["WHO_CST_KO_031"],
    },
    {
        "id": "caregiver",
        "query": "아이를 돌보느라 제가 너무 지치고 잠도 부족해요.",
        "target_ids": ["WHO_CST_KO_049"],
    },
]

client = chromadb.PersistentClient(
    path=str(BASE_DIR / "chroma_db")
)
collection = client.get_collection(
    name="who_cst_bge_m3_v1",
    embedding_function=None,
)

data = collection.get(include=["documents"])
ids = data["ids"]
documents = data["documents"]
document_by_id = dict(zip(ids, documents))

if not ids:
    raise ValueError("DB에 청크가 없습니다.")

for case in TEST_CASES:
    for target_id in case["target_ids"]:
        if target_id not in document_by_id:
            raise ValueError(f"평가 대상 청크가 없습니다: {target_id}")

print("BGE-M3 로딩 중...", flush=True)
embedder = SentenceTransformer("BAAI/bge-m3", device="cpu")

print("리랭킹 모델 로딩 중...", flush=True)
reranker = CrossEncoder(
    "BAAI/bge-reranker-v2-m3",
    device="cpu",
    max_length=1024,
)

rows = []


def record_result(case, method, ranked_ids, seconds):
    target_ranks = {
        target_id: (
            ranked_ids.index(target_id) + 1
            if target_id in ranked_ids
            else None
        )
        for target_id in case["target_ids"]
    }

    found_ranks = [
        rank
        for rank in target_ranks.values()
        if rank is not None
    ]

    best_rank = min(found_ranks) if found_ranks else None

    row = {
        "case_id": case["id"],
        "query": case["query"],
        "method": method,
        "target_ranks": json.dumps(
            target_ranks,
            ensure_ascii=False,
        ),
        "best_target_rank": best_rank,
        "hit_at_3": int(
            best_rank is not None and best_rank <= 3
        ),
        "target_recall_at_3": sum(
            rank is not None and rank <= 3
            for rank in target_ranks.values()
        ) / len(target_ranks),
        "seconds": round(seconds, 3),
        "top3_ids": json.dumps(ranked_ids[:3]),
    }

    rows.append(row)

    print(
        f"{case['id']} | {method} | "
        f"근거 순위: {target_ranks} | {seconds:.2f}초",
        flush=True,
    )


def rerank(query, candidate_ids):
    pairs = [
        [query, document_by_id[chunk_id]]
        for chunk_id in candidate_ids
    ]

    for chunk_id, pair in zip(candidate_ids, pairs):
        tokens = reranker.tokenizer(
            pair[0],
            pair[1],
            truncation=False,
        )["input_ids"]

        if len(tokens) > 1024:
            raise ValueError(
                f"{chunk_id}: 질문과 본문이 1024토큰을 초과합니다."
            )

    # 길이 검사는 시간 측정에서 제외
    start = time.perf_counter()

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

    ranked_ids = [candidate_ids[index] for index in order]
    seconds = time.perf_counter() - start

    return ranked_ids, seconds


for case in TEST_CASES:
    query = case["query"]
    print(f"\n질문: {query}", flush=True)

    query_tokens = embedder.tokenizer(
        query,
        truncation=False,
    )["input_ids"]

    if len(query_tokens) > embedder.max_seq_length:
        raise ValueError("질문이 임베딩 모델의 입력 한도를 초과합니다.")

    # 1. BGE-M3 단독 검색
    start = time.perf_counter()

    query_vector = embedder.encode(
        [query],
        normalize_embeddings=True,
    )

    result = collection.query(
        query_embeddings=query_vector.tolist(),
        n_results=len(ids),
        include=["distances"],
    )

    bge_seconds = time.perf_counter() - start
    bge_ranked_ids = result["ids"][0]

    record_result(
        case,
        "bge_m3",
        bge_ranked_ids,
        bge_seconds,
    )

    # 2. BGE-M3 상위 20개만 리랭킹
    candidate_ids = bge_ranked_ids[:20]

    ranked_ids, rerank_seconds = rerank(
        query,
        candidate_ids,
    )

    record_result(
        case,
        "bge_top20_rerank",
        ranked_ids,
        bge_seconds + rerank_seconds,
    )

    # 3. 전체 문단 리랭킹
    ranked_ids, rerank_seconds = rerank(query, ids)

    record_result(
        case,
        "rerank_all",
        ranked_ids,
        rerank_seconds,
    )

# 이전 결과를 덮어쓰지 않도록 별도 파일에 저장
output_path = BASE_DIR / "evaluation_results_3methods.csv"

with output_path.open(
    "w",
    encoding="utf-8-sig",
    newline="",
) as file:
    writer = csv.DictWriter(file, fieldnames=list(rows[0]))
    writer.writeheader()
    writer.writerows(rows)

print(f"\n평가 결과 저장 완료: {output_path}")