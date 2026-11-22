package com.example.app   // ← 본인 앱의 패키지 이름으로 바꾸기

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AiClient {
    // 에뮬레이터: 10.0.2.2 (= 내 PC의 localhost)
    // 실제 폰: PC의 와이파이 IP (예: http://192.168.0.12:8000), 폰과 PC가 같은 와이파이여야 함
    const val BASE_URL = "http://10.0.2.2:8000"

    /** 메인 스레드에서 부르면 앱이 죽는다. 반드시 백그라운드(Thread 등)에서 호출. */
    private fun post(path: String, body: JSONObject): JSONObject {
        val conn = (URL("$BASE_URL$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 10000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw RuntimeException("서버 오류 $code: $text")
        return JSONObject(text)
    }

    /** 전체 파이프라인 (이상 탐지 -> 운동 -> 분류). childId는 영문/숫자/_/- 만. 아이별 상태가 서버에 쌓인다. */
    fun predict(childId: String, window: JSONObject, baseline: JSONObject? = null): JSONObject {
        val body = JSONObject().put("child_id", childId).put("window", window)
        if (baseline != null) body.put("baseline", baseline)
        return post("/predict", body)
    }

    /** 3단계(분류)만. 연결 확인용. 상태를 저장하지 않는다. */
    fun classify(window: JSONObject, baseline: JSONObject? = null): JSONObject {
        val body = JSONObject().put("window", window)
        if (baseline != null) body.put("baseline", baseline)
        return post("/classify", body)
    }
}

/* 사용 예 (Activity 안, 버튼 클릭 등에서). ※ 안드로이드 환경에서 실행해 보지 않은 코드다.

val window = JSONObject()
    .put("acc_mean", 63.4).put("acc_std", 0.3).put("acc_max", 66.0)
    .put("eda_mean", 12.0).put("eda_std", 0.8).put("eda_slope", 0.0)
    .put("hr_mean", 88.0).put("hr_std", 6.2)         // 심박 품질 미달이면 이 두 줄을 빼기
    .put("bvp_hr", 88.0).put("bvp_pass_70_min10", true)
// 전체 흐름(predict)에서는 이상으로 판단될 때를 위해 10초 ACC 6조각도 넣어야 한다
val acc10 = org.json.JSONArray()
repeat(6) { acc10.put(JSONObject().put("acc_mean", 63.5).put("acc_std", 0.5).put("acc_max", 66.0)) }
window.put("acc_10s_windows", acc10)

Thread {
    try {
        val r = AiClient.classify(window)           // 처음 연결 확인은 classify, 전체 흐름은 AiClient.predict("child1", window)
        val prob = if (r.isNull("prob_stress")) "-" else "%.2f".format(r.getDouble("prob_stress"))
        runOnUiThread { resultText.text = "상태 ${r.getString("status")} / 확률 $prob / 녹음 ${r.getBoolean("record")} / 알림 ${r.getBoolean("alert")}" }
    } catch (e: Exception) {
        runOnUiThread { resultText.text = "실패: ${e.message}" }
    }
}.start()
*/
