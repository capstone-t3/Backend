"""Shared WHO CST retrieval. Scores are ranking signals, never applicability probabilities."""
import json
import math
from pathlib import Path


class MissingEvidence(ValueError):
    pass


def collect_evidence(chunks, selected_ids):
    evidence = {}

    def add(chunk_id):
        if chunk_id in evidence:
            return
        if chunk_id not in chunks:
            raise MissingEvidence(f"필수 연결 근거가 없습니다: {chunk_id}")
        chunk = chunks[chunk_id]
        evidence[chunk_id] = chunk
        required = chunk["metadata"].get("required_context_chunk_ids", "[]")
        if isinstance(required, str):
            required = json.loads(required)
        if not isinstance(required, list) or any(not isinstance(x, str) for x in required):
            raise ValueError("invalid required evidence metadata")
        for reference in required:
            add(reference)

    for chunk_id in selected_ids:
        add(chunk_id)
    return list(evidence.values())


class WhoRetriever:
    rerank_batch_size = 1

    def __init__(self, db_path=None, rerank_batch_size=1):
        import chromadb
        from sentence_transformers import SentenceTransformer, CrossEncoder
        path = Path(db_path) if db_path else Path(__file__).resolve().parent / "chroma_db"
        # Do not silently create an empty database when deployment paths are wrong.
        if not (path / "chroma.sqlite3").is_file():
            raise RuntimeError("WHO index is not configured")
        self.collection = chromadb.PersistentClient(path=str(path)).get_collection(
            name="who_cst_bge_m3_v1", embedding_function=None)
        data = self.collection.get(include=["documents", "metadatas"])
        self.chunks = {key: {"id": key, "text": text, "metadata": metadata or {}}
                       for key, text, metadata in zip(data["ids"], data["documents"], data["metadatas"])}
        if not self.chunks:
            raise RuntimeError("WHO index is empty")
        self.embedder = SentenceTransformer("BAAI/bge-m3", device="cpu")
        self.reranker = CrossEncoder("BAAI/bge-reranker-v2-m3", device="cpu", max_length=1024)
        self.rerank_batch_size = rerank_batch_size

    def search(self, query):
        if not query.strip() or len(self.embedder.tokenizer(query, truncation=False)["input_ids"]) > self.embedder.max_seq_length:
            raise ValueError("invalid retrieval query length")
        vectors = self.embedder.encode([query], normalize_embeddings=True)
        result = self.collection.query(query_embeddings=vectors.tolist(),
                                       n_results=min(20, len(self.chunks)), include=["distances"])
        ids = result["ids"][0]
        if not ids:
            return [], []
        pairs = [[query, self.chunks[key]["text"]] for key in ids]
        for pair in pairs:
            if len(self.reranker.tokenizer(*pair, truncation=False)["input_ids"]) > 1024:
                raise ValueError("retrieval pair exceeds token limit")
        scores = self.reranker.predict(pairs, batch_size=self.rerank_batch_size, show_progress_bar=False)
        if any(not math.isfinite(float(x)) for x in scores):
            raise ValueError("invalid ranking score")
        order = sorted(range(len(ids)), key=lambda index: float(scores[index]), reverse=True)
        selected = [ids[index] for index in order[:3]]
        ranking = [{"chunkId": ids[index], "score": float(scores[index])} for index in order]
        return selected, ranking

    def retrieve(self, query):
        selected, ranking = self.search(query)
        return collect_evidence(self.chunks, selected), ranking

    def additional_evidence(self, ranking, seen):
        ids = [entry["chunkId"] for entry in ranking[3:10] if entry["chunkId"] not in seen]
        # A missing dependency invalidates that candidate, not the other ranked documents.
        additional = {}
        for chunk_id in ids:
            try:
                for chunk in collect_evidence(self.chunks, [chunk_id]):
                    additional[chunk["id"]] = chunk
            except MissingEvidence:
                continue
        return list(additional.values())
