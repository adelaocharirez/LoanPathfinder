const labels = {
  LIKELY_QUALIFIED: "Likely qualified",
  NEEDS_REVIEW: "Needs review",
  UNLIKELY_QUALIFIED: "Unlikely qualified"
};
const $ = id => document.getElementById(id);
let openId = null;

// staff sign-in is a header for now (plan.md, design question 1)
function api(path, options = {}) {
  const headers = { "X-Staff-Id": $("staffId").value.trim(), "X-Staff-Role": "LOAN_OFFICER", ...options.headers };
  return fetch(path, { ...options, headers });
}

function cell(text) {
  const td = document.createElement("td");
  td.textContent = text;
  return td;
}

async function loadQueue() {
  const params = new URLSearchParams({ status: $("statusFilter").value });
  if ($("recFilter").value) params.set("recommendation", $("recFilter").value);
  if ($("search").value.trim()) params.set("search", $("search").value.trim());
  const page = await (await api(`/api/review/queue?${params}`)).json();

  $("queueRows").replaceChildren(...page.rows.map(row => {
    const tr = document.createElement("tr");
    tr.append(cell(row.applicationId), cell(new Date(row.submittedAt).toLocaleString()),
      cell(labels[row.recommendation]), cell(row.principalReason));
    tr.tabIndex = 0;
    tr.classList.toggle("open", row.applicationId === openId);
    tr.addEventListener("click", () => openCase(row.applicationId));
    tr.addEventListener("keydown", e => { if (e.key === "Enter") openCase(row.applicationId); });
    return tr;
  }));
  $("queueEmpty").classList.toggle("hidden", page.rows.length > 0);
}

async function openCase(id) {
  openId = id;
  const c = await (await api(`/api/review/cases/${id}`)).json();
  const a = c.application;

  $("caseEmpty").classList.add("hidden");
  $("caseBody").classList.remove("hidden");
  $("caseBanner").className = "verdict " + a.recommendation;
  $("caseRec").textContent = "System says: " + labels[a.recommendation];

  const money = n => n == null ? "deleted" : "$" + Number(n).toLocaleString("en-US");
  const facts = [
    ["Application", a.id], ["Status", a.status.toLowerCase()],
    ["Income", money(a.annualIncome)], ["Monthly debt", money(a.monthlyDebt)],
    ["Loan", `${money(a.loanAmount)} over ${a.termMonths ?? "?"} months`], ["Rule set", "v" + a.ruleSetVersion]
  ];
  $("caseFacts").replaceChildren(...facts.map(([k, v]) => {
    const span = document.createElement("span");
    const b = document.createElement("b");
    b.textContent = v;
    span.append(k + " ", b);
    return span;
  }));

  $("caseReasons").replaceChildren(...a.reasons.map(r => {
    const tr = document.createElement("tr");
    const result = cell(r.metGuideline ? "Meets it" : "Doesn't meet it");
    result.className = r.metGuideline ? "met" : "notmet";
    tr.append(cell(r.factor), cell(r.applicantValue), cell(r.guideline), result);
    return tr;
  }));

  // the override outcome has to be different from the recommendation
  $("newOutcome").replaceChildren(...Object.keys(labels).filter(k => k !== a.recommendation).map(k => {
    const o = document.createElement("option");
    o.value = k;
    o.textContent = labels[k];
    return o;
  }));

  const decided = c.decision;
  $("decisionForm").classList.toggle("hidden", a.status !== "PENDING");
  $("decidedNote").classList.toggle("hidden", !decided && a.status === "PENDING");
  $("decidedNote").textContent = decided
    ? `${decided.decision === "CONFIRM" ? "Confirmed" : "Overridden"} by ${decided.officerId}: ${labels[decided.finalOutcome]}`
    : `This application is ${a.status.toLowerCase()} and can't be decided.`;
  $("decisionError").classList.add("hidden");
  $("justification").value = "";

  $("trail").replaceChildren(...c.auditTrail.map(e => {
    const li = document.createElement("li");
    const when = new Date(e.timestamp).toLocaleString();
    const name = v => labels[v] || v;
    const change = e.afterData ? `: ${e.beforeData ? name(e.beforeData) + " → " : ""}${name(e.afterData)}` : "";
    li.textContent = `${when}: ${e.action} by ${e.actor}${change}${e.comment ? ` ("${e.comment}")` : ""}`;
    return li;
  }));
  loadQueue();
}

document.querySelectorAll("input[name=decision]").forEach(r =>
  r.addEventListener("change", () =>
    $("overrideFields").classList.toggle("hidden", r.value !== "OVERRIDE" || !r.checked)));

$("decisionForm").addEventListener("submit", async event => {
  event.preventDefault();
  const decision = document.querySelector("input[name=decision]:checked").value;
  const body = { decision };
  if (decision === "OVERRIDE") {
    body.newOutcome = $("newOutcome").value;
    body.justification = $("justification").value;
  }
  const res = await api(`/api/review/cases/${openId}/decision`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  if (!res.ok) {
    const err = await res.json();
    $("decisionError").textContent = err.fieldErrors ? Object.values(err.fieldErrors).join(" ") : err.message;
    $("decisionError").classList.remove("hidden");
    return;
  }
  openCase(openId);
});

["statusFilter", "recFilter"].forEach(id => $(id).addEventListener("change", loadQueue));
$("search").addEventListener("input", loadQueue);
loadQueue();
