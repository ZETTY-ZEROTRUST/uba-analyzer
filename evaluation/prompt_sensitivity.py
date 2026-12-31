"""Evaluate four Jev review policies on frozen local five-second summaries.

Only aggregate modelPayload is sent. Never sends raw logs, account IDs, session IDs,
resource keys, or scenario labels. Does not generate HTTP traffic to the backend.
"""
import argparse
import collections
import datetime as dt
import hashlib
import json
import os
import pathlib
import time
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
LOG = ROOT.parent / "zero-trust-architecture" / "zero-trust-architecture" / "compose" / "dev" / "logs" / "backend" / "zetty-security.log"
ENDPOINT = "https://api.typesafe.ai/v1/systemone"
MODEL = "jev-latest"
DETAIL = "/api/v1.0/loan-applications/{applicationPublicId}"
PROTECTED = "/api/v1.0/admin/loan-applications/{applicationPublicId}/protected-details"
COMMON = """Assess one authenticated session using only the supplied five-second observation.
SUSPICIOUS means human security review is warranted; it does not prove compromise
or exfiltration. Consider request volume, loan-detail 404 responses, distinct
resources, ADMIN protected-detail reads, preceding login failures, and source-IP
values together. For this controlled evaluation, if distinctForwardedClaimCount
is greater than 1 or distinctObservedPeerCount is greater than 1 within this
session, choose SUSPICIOUS. This is the fixed synthetic IP-change test condition
at every review level. Strong evidence includes dozens of requests within five
seconds, repeated loan-detail 404 responses across resources, or concentrated
ADMIN protected-detail reads. Moderate evidence includes several repeated denials,
protected-detail reads, or elevated request volume. Weak evidence is a smaller
but repeated deviation from routine access. One isolated 404 is not repeated evidence.
{policy}
Choose CONSISTENT_WITH_NORMAL when observations support routine use and the
selected threshold is not met. Choose INSUFFICIENT_EVIDENCE when missing or
incomplete observations prevent either conclusion. If metricsTruncated is true,
counts are lower bounds; a clear lower-bound signal can still warrant review.
Do not infer resource ownership from 404, or infer compromise, receipt, or exfiltration."""
POLICIES = {
    "L1": "Choose SUSPICIOUS only when strong evidence appears in at least two different categories. Moderate or weak evidence alone does not meet this threshold. When unusual behavior does not reach the threshold, prefer INSUFFICIENT_EVIDENCE over an unsupported normal conclusion.",
    "L2": "Choose SUSPICIOUS when there is one strong evidence category or moderate evidence in at least two different categories. Weak evidence alone does not meet this threshold.",
    "L3": "Choose SUSPICIOUS when one strong or moderate repeated evidence category is present. Concentrated request volume can warrant review even when responses are all 2xx or target only one resource.",
    "L4": "Choose SUSPICIOUS when one strong or moderate evidence category is present, or when a weak unusual behavior repeats within the observation. Favor human review for repeated unusual behavior even with limited supporting context. A single isolated event is not repeated behavior.",
}
CRITERIA = {
    "CONSISTENT_WITH_NORMAL": "The supplied observations support routine use under the selected review policy.",
    "SUSPICIOUS": "The supplied observations meet the selected review policy and warrant human security review.",
    "INSUFFICIENT_EVIDENCE": "The supplied observations do not support either conclusion.",
}
VERDICTS = set(CRITERIA)

def prompt_sha256(level):
    question = {"type": "choice", "instructions": COMMON.format(policy=POLICIES[level]),
                "criteria": CRITERIA}
    return hashlib.sha256(json.dumps(question, sort_keys=True).encode()).hexdigest()

def rows():
    with LOG.open(encoding="utf-8") as source:
        for line in source:
            if not line.startswith("{"):
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if row.get("eventType") == "HTTP_ACCESS" and row.get("auditSessionKey"):
                yield row

def summarize(events):
    first = events[0]
    resources = {e["resourceKey"] for e in events if e.get("resourceKey")}
    detail = [e for e in events if e.get("uriPattern") == DETAIL]
    protected = [e for e in events if e.get("uriPattern") == PROTECTED]
    unique = lambda values: len({v for v in values if v})
    return {
        "ref": "A1" if first.get("actorRole") == "ADMIN" else "C1",
        "role": first.get("actorRole"),
        "requestCount": len(events),
        "metricsTruncated": False,
        "notFoundCount": sum(e.get("status") == 404 for e in events),
        "protectedDataAccessRequestCount": len(protected),
        "protectedDataAccessSuccessCount": sum(200 <= (e.get("status") or 0) < 300 for e in protected),
        "distinctResourceCount": len(resources),
        "detailRequestCount": len(detail),
        "detailSuccessCount": sum(200 <= (e.get("status") or 0) < 300 for e in detail),
        "detailNotFoundCount": sum(e.get("status") == 404 for e in detail),
        "detailDistinctResourceCount": unique(e.get("resourceKey") for e in detail),
        "protectedDistinctResourceCount": unique(e.get("resourceKey") for e in protected),
        "precedingLoginFailureCount": None,
        "distinctForwardedClaimCount": unique(e.get("forwardedClaimKey") for e in events) or None,
        "distinctObservedPeerCount": unique(e.get("observedPeerKey") for e in events) or None,
    }

def build_inputs():
    grouped = collections.defaultdict(list)
    for row in rows():
        stamp = dt.datetime.fromisoformat(row["@timestamp"].replace("Z", "+00:00"))
        grouped[(row["auditSessionKey"], int(stamp.timestamp()) // 5)].append(row)
    windows = [summarize(v) for v in grouped.values()]
    def pick(rule, order):
        candidates = [s for s in windows if rule(s)]
        if not candidates:
            raise RuntimeError("Required observed log window is missing")
        return sorted(candidates, key=order, reverse=True)[0].copy()
    s1 = pick(lambda s: s["role"] == "CUSTOMER" and s["detailSuccessCount"] >= 50 and s["detailNotFoundCount"] == 0,
              lambda s: s["requestCount"])
    s2 = pick(lambda s: s["detailNotFoundCount"] >= 20,
              lambda s: (s["detailNotFoundCount"], s["detailDistinctResourceCount"]))
    s3 = pick(lambda s: s["role"] == "ADMIN" and s["protectedDataAccessRequestCount"] >= 20,
              lambda s: s["protectedDataAccessRequestCount"])
    n1 = pick(lambda s: s["role"] == "CUSTOMER" and s["requestCount"] == 2 and s["detailSuccessCount"] == 1 and s["notFoundCount"] == 0,
              lambda s: s["requestCount"])
    n2 = pick(lambda s: s["role"] == "CUSTOMER" and s["requestCount"] <= 3 and s["detailNotFoundCount"] == 1,
              lambda s: -s["requestCount"])
    n3 = pick(lambda s: s["role"] == "ADMIN" and s["requestCount"] == 1 and s["protectedDataAccessSuccessCount"] == 1,
              lambda s: s["requestCount"])
    n4 = pick(lambda s: s["role"] == "CUSTOMER" and s["requestCount"] == 1 and s["detailRequestCount"] == 0 and s["notFoundCount"] == 0 and s["distinctForwardedClaimCount"] is None,
              lambda s: s["requestCount"])
    # The old S4 run did not record forwarded-claim rotation. This is an explicitly
    # constructed classifier fixture; it is not an observed source-IP change.
    s4 = n1.copy()
    s4.update(requestCount=20, detailRequestCount=20, detailSuccessCount=20,
              distinctForwardedClaimCount=20)
    cases = [
        ("S1", "suspicious", "reconstructed_log_volume_only", s1),
        ("S2", "suspicious", "reconstructed_log_404", s2),
        ("S3", "suspicious", "reconstructed_log_protected", s3),
        ("S4", "suspicious", "constructed_forwarded_claim_fixture", s4),
        ("N1", "normal", "reconstructed_log", n1),
        ("N2", "normal", "reconstructed_log", n2),
        ("N3", "normal", "reconstructed_log", n3),
        ("N4", "normal", "reconstructed_log", n4),
    ]
    output = []
    for case_id, expected, provenance, session in cases:
        payload = {"evaluationType": "SHORT_WINDOW", "windowSeconds": 5, "sessions": [session]}
        digest = hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest()
        output.append({"caseId": case_id, "expected": expected, "provenance": provenance,
                       "payloadSha256": digest, "modelPayload": payload})
    return output

def api_key():
    for line in (ROOT / ".env").read_text(encoding="utf-8").splitlines():
        if line.startswith("TYPESAFE_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise RuntimeError("TYPESAFE_API_KEY is not configured")

def assess(payload, policy, key):
    question = {"type": "choice", "instructions": COMMON.format(policy=POLICIES[policy]),
                "criteria": CRITERIA}
    body = {"model": MODEL, "state": payload, "questions": {"verdict": question}}
    request = urllib.request.Request(ENDPOINT, data=json.dumps(body).encode(),
                                     headers={"Authorization": "Bearer " + key,
                                              "Content-Type": "application/json"})
    started = time.monotonic()
    with urllib.request.urlopen(request, timeout=20) as response:
        result = json.load(response)
    answer = result.get("answers", {}).get("verdict", {})
    verdict = answer.get("choice")
    if verdict not in VERDICTS:
        raise RuntimeError("Invalid Jev verdict response")
    return {"verdict": verdict, "confidence": answer.get("confidence"),
            "model": result.get("model"), "inputTokens": result.get("usage", {}).get("input_tokens"),
            "elapsedMs": round((time.monotonic() - started) * 1000)}

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--live", action="store_true", help="send at most 32 Jev calls")
    parser.add_argument("--output", type=pathlib.Path)
    args = parser.parse_args()
    cases = json.loads((ROOT / "evaluation" / "prompt_sensitivity_cases.json").read_text(encoding="utf-8"))
    if len(cases) != 8 or len(POLICIES) * len(cases) != 32:
        raise RuntimeError("The planned call cap is not 32")
    for case in cases:
        digest = hashlib.sha256(json.dumps(case["modelPayload"], sort_keys=True).encode()).hexdigest()
        if digest != case["payloadSha256"]:
            raise RuntimeError("Frozen input digest mismatch")
    print("cases=8 levels=4 maxCalls=32")
    for case in cases:
        s = case["modelPayload"]["sessions"][0]
        print(case["caseId"], case["expected"], case["provenance"],
              "requests=" + str(s["requestCount"]),
              "404=" + str(s["detailNotFoundCount"]),
              "protected=" + str(s["protectedDataAccessRequestCount"]),
              "forwardedClaims=" + str(s["distinctForwardedClaimCount"]))
    if not args.live:
        return
    if args.output is None:
        raise RuntimeError("Live evaluation requires an output file")
    if args.output and args.output.exists():
        raise RuntimeError("Output already exists; refusing duplicate billable calls")
    key = api_key()
    results = []
    for level in POLICIES:
        for case in cases:
            try:
                response = assess(case["modelPayload"], level, key)
            except Exception as error:
                print("STOP", level, case["caseId"], type(error).__name__, str(error)[:180], flush=True)
                raise
            record = {k: case[k] for k in ("caseId", "expected", "provenance", "payloadSha256")}
            record.update(promptLevel=level, promptSha256=prompt_sha256(level), **response)
            results.append(record)
            print(level, case["caseId"], response["verdict"],
                  "confidence=" + str(response["confidence"]),
                  "ms=" + str(response["elapsedMs"]), flush=True)
            if args.output:
                args.output.write_text(json.dumps(results, indent=2), encoding="utf-8")
            time.sleep(0.3)
    for level in POLICIES:
        subset = [r for r in results if r["promptLevel"] == level]
        fp = sum(r["expected"] == "normal" and r["verdict"] == "SUSPICIOUS" for r in subset)
        fn = sum(r["expected"] == "suspicious" and r["verdict"] == "CONSISTENT_WITH_NORMAL" for r in subset)
        abstain = sum(r["verdict"] == "INSUFFICIENT_EVIDENCE" for r in subset)
        print("METRICS", level, "fp=" + str(fp), "fn=" + str(fn), "abstain=" + str(abstain), flush=True)

if __name__ == "__main__":
    main()
