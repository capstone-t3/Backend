from openai import OpenAI

client = OpenAI()

response = client.responses.create(
    model="gpt-4.1-mini",
    input="한국어로 '답변 생성 테스트 성공'이라고만 답해주세요.",
    max_output_tokens=50,
    store=False,
)

print(response.output_text)