from pathlib import Path

import kagglehub

print("WESAD 다운로드를 시작합니다.")

path = kagglehub.dataset_download(
    "orvile/wesad-wearable-stress-affect-detection-dataset"
)

print("다운로드 완료!")
print("저장된 폴더:", path)

# 다운로드한 폴더 안에서 S2.pkl 찾기
s2_files = list(Path(path).rglob("S2.pkl"))

if s2_files:
    for file in s2_files:
        print("S2.pkl 위치:", file)
else:
    print("S2.pkl을 찾지 못했습니다. 저장된 폴더의 파일 구성을 확인하세요.")