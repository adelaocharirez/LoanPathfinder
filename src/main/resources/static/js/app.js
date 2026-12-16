const labels = {
  LIKELY_QUALIFIED: "Likely qualified",
  NEEDS_REVIEW: "Needs review",
  UNLIKELY_QUALIFIED: "Unlikely qualified",
  EXCELLENT: "Excellent", GOOD: "Good", FAIR: "Fair", POOR: "Poor"
};
const $ = id => document.getElementById(id);
const steps = [...document.querySelectorAll(".step")];
const dots = [...document.querySelectorAll(".steps li")];
let current = 0;
let lastId = null;

// ---- step by step form ----

function showStep(i) {
  current = i;
  steps.forEach((s, n) => s.hidden = n !== i);
  dots.forEach((d, n) => {
    d.classList.toggle("on", n === i);
    d.classList.toggle("done", n < i);
  });
  $("backButton").hidden = i === 0;
  $("nextButton").textContent = i === steps.length - 1 ? "See my result" : "Continue";
  $("formError").classList.add("hidden");
  steps[i].querySelector("input").focus();
}

function stepIsValid() {
  const bad = [...steps[current].querySelectorAll("input, select")].find(f => !f.checkValidity());
  if (bad) bad.reportValidity();
  return !bad;
}

$("backButton").addEventListener("click", () => showStep(current - 1));

$("applicationForm").addEventListener("submit", event => {
  event.preventDefault();
  if (!stepIsValid()) return;
  if (current < steps.length - 1) showStep(current + 1);
  else submit();
});

// ---- live feedback while typing ----

function bandFor(score) {
  if (score >= 740) return "Excellent";
  if (score >= 670) return "Good";
  if (score >= 580) return "Fair";
  return "Poor";
}

function updateScore(value) {
  $("creditScore").value = value;
  $("scoreSlider").value = value;
  $("liveBand").textContent = bandFor(Number(value));
}
$("creditScore").addEventListener("input", e => updateScore(e.target.value));
$("scoreSlider").addEventListener("input", e => updateScore(e.target.value));

// same payment formula the server uses, only for the preview
function updatePayment() {
  const amount = Number($("loanAmount").value);
  const months = Number($("termMonths").value);
  const rate = 0.09 / 12;
  const payment = amount > 0 ? amount * rate / (1 - Math.pow(1 + rate, -months)) : 0;
  $("livePayment").textContent = "$" + Math.round(payment).toLocaleString("en-US");
}
$("loanAmount").addEventListener("input", updatePayment);
$("termMonths").addEventListener("change", updatePayment);
updatePayment();

// ---- submit and show the result ----

async function submit() {
  const form = {
    annualIncome: Number($("annualIncome").value),
    monthlyDebt: Number($("monthlyDebt").value),
    creditScore: Number($("creditScore").value),
    loanAmount: Number($("loanAmount").value),
    termMonths: Number($("termMonths").value),
    acknowledged: $("acknowledged").checked
  };
  const email = $("email").value.trim();
  if (email) form.email = email;

  try {
    // after "Edit my answers", resubmit so the old application is marked Superseded
    const url = lastId ? `/api/applications/${lastId}/resubmit` : "/api/applications";
    const res = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(form)
    });
    const created = await res.json();
    if (res.status === 400 && created.fieldErrors) {
      showFieldErrors(created.fieldErrors);
      return;
    }
    if (!res.ok) throw new Error(created.message);
    lastId = created.applicationId;
    const result = await (await fetch(`/api/applications/${created.applicationId}/result`)).json();
    showResult(result);
  } catch (e) {
    $("formError").textContent = "We couldn't calculate your result. Check your numbers and try again.";
    $("formError").classList.remove("hidden");
  }
}

// the server checks every field too, so show its messages on the step that has the problem
function showFieldErrors(fieldErrors) {
  const first = Object.keys(fieldErrors)[0];
  const step = steps.findIndex(s => s.querySelector("#" + first));
  if (step >= 0) showStep(step);
  $("formError").textContent = Object.values(fieldErrors).join(" ");
  $("formError").classList.remove("hidden");
}

function showResult(r) {
  const dti = Number(r.dtiPercent);
  $("banner").className = "verdict " + r.recommendation;
  $("verdictText").textContent = labels[r.recommendation] || r.recommendation;
  $("appId").textContent = r.applicationId;
  $("band").textContent = labels[r.creditBand] || r.creditBand;
  $("principal").textContent = r.principalReason;
  $("dti").textContent = dti.toFixed(1) + "%";
  $("youLabel").textContent = "You " + dti.toFixed(1) + "%";

  $("reasonRows").replaceChildren(...r.reasons.map(reasonRow));
  const tips = r.suggestions || [];
  $("suggestions").replaceChildren(...tips.map(s => {
    const li = document.createElement("li");
    li.textContent = s.message;
    return li;
  }));
  $("whatIf").classList.toggle("hidden", tips.length === 0);
  $("disclaimer").textContent = r.disclaimer;

  $("formCard").classList.add("hidden");
  $("resultCard").classList.remove("hidden");

  // the scale runs 0 to 60%, start the marker at 0 so it slides over
  $("youMarker").style.left = "0%";
  requestAnimationFrame(() => requestAnimationFrame(() => {
    $("youMarker").style.left = Math.min(dti / 60 * 100, 100) + "%";
  }));
}

function reasonRow(row) {
  const tr = document.createElement("tr");
  for (const text of [row.factor, row.applicantValue, row.guideline]) {
    const td = document.createElement("td");
    td.textContent = text;
    tr.appendChild(td);
  }
  const status = document.createElement("td");
  status.textContent = row.metGuideline ? "Meets it" : "Doesn't meet it";
  status.className = row.metGuideline ? "met" : "notmet";
  tr.appendChild(status);
  return tr;
}

$("editButton").addEventListener("click", () => {
  $("resultCard").classList.add("hidden");
  $("formCard").classList.remove("hidden");
  showStep(0);
});
