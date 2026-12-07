"use strict";

const $ = (id) => document.getElementById(id);
const labTests = [
  { id: "HEMOGLOBIN", label: "Hemoglobin", units: ["g/dL", "g/L"] },
  { id: "MCV", label: "MCV · Mean corpuscular volume", units: ["fL"] },
  { id: "FERRITIN", label: "Ferritin", units: ["ng/mL", "µg/L"] },
];
const stateLabels = {
  LOW: "Below range", HIGH: "Above range", WITHIN: "Within range",
  NO_RANGE: "Range unavailable", MISSING: "Result unavailable",
};
let sourceRows = new Map();
let formFields = new Map();
let originalUrl;
let activeUpload = false;

function node(tag, text, className) {
  const element = document.createElement(tag);
  if (text !== undefined) element.textContent = text;
  if (className) element.className = className;
  return element;
}

function status(id, message = "", error = false) {
  const element = $(id);
  element.textContent = message;
  element.hidden = !message;
  element.classList.toggle("error", error);
}

function progress(step) {
  document.querySelectorAll("[data-step]").forEach((item) => {
    const index = Number(item.dataset.step);
    item.classList.toggle("done", index < step);
    if (index === step) item.setAttribute("aria-current", "step");
    else item.removeAttribute("aria-current");
  });
}

function renderFields() {
  formFields = new Map();
  const panels = labTests.map((test) => {
    const panel = node("fieldset");
    const match = sourceRows.get(test.id);
    const suggested = match?.suggested;
    panel.append(node("legend", test.label));
    const fields = node("div", undefined, "fields");
    const inputs = {};
    for (const [key, title] of [["value", "Result"], ["unit", "Unit"], ["lower", "Range low"], ["upper", "Range high"]]) {
      const label = node("label", title);
      const isUnit = key === "unit";
      const input = node(isUnit ? "select" : "input");
      input.id = test.id + "-" + key;
      if (isUnit) {
        for (const unit of ["", ...test.units]) input.add(new Option(unit || "Select unit", unit));
        const readUnit = (suggested?.unit || "").toLowerCase().replace("μ", "µ").replace("ug/l", "µg/l");
        input.value = test.units.find((unit) => unit.toLowerCase() === readUnit) || "";
      } else {
        input.type = "text";
        input.inputMode = "decimal";
        input.placeholder = "—";
        input.maxLength = 14;
        input.value = suggested?.[key] ?? "";
      }
      label.append(input);
      fields.append(label);
      inputs[key] = input;
    }
    panel.append(fields);
    if (match?.note) panel.append(node("p", match.note, "field-note"));
    if (match?.sources?.length) {
      const details = node("details");
      details.append(node("summary", "Report excerpt"));
      for (const source of match.sources) {
        details.append(node("pre", "Page " + source.page + "\n" + source.excerpt));
      }
      panel.append(details);
    }
    formFields.set(test.id, inputs);
    return panel;
  });
  $("values").replaceChildren(...panels);
}

function clearOriginal() {
  if (originalUrl) URL.revokeObjectURL(originalUrl);
  originalUrl = undefined;
  $("open-original").removeAttribute("href");
  $("original-image").replaceChildren();
  $("source-pages").replaceChildren();
  $("original").hidden = true;
}

function startReview(file, documentResult) {
  const extraction = documentResult?.extraction;
  clearOriginal();
  sourceRows = new Map((extraction?.rows || []).map((row) => [row.test, row]));
  renderFields();
  $("report-name").textContent = file?.name || "Manual entry";
  $("confirmed").checked = false;
  $("use-ai").checked = false;
  $("result").hidden = true;
  $("add").hidden = true;
  $("review").hidden = false;
  status("analysis-status");
  progress(2);
  if (file) {
    originalUrl = URL.createObjectURL(file.slice(0, file.size, documentResult.mediaType));
    $("open-original").href = originalUrl;
    $("original").hidden = false;
    if (["image/jpeg", "image/png"].includes(documentResult.mediaType)) {
      const image = node("img");
      image.src = originalUrl;
      image.alt = "Uploaded report";
      $("original-image").replaceChildren(image);
    }
    $("source-details").hidden = !extraction?.pages?.length;
    $("source-details").open = false;
    for (const page of extraction?.pages || []) {
      $("source-pages").append(node("pre", "Page " + page.number + " · " + page.method + "\n" + page.text));
    }
    if (!extraction.rows.some((row) => row.suggested)) {
      status("analysis-status", "No supported values could be filled automatically. Check the original and enter any of the three supported results you can verify.");
    }
  }
  $("review-title").focus();
}

function reset() {
  clearOriginal();
  sourceRows.clear();
  formFields.clear();
  $("values").replaceChildren();
  $("review").hidden = true;
  $("result").hidden = true;
  $("add").hidden = false;
  $("file").value = "";
  status("upload-status");
  status("analysis-status");
  progress(1);
  $("choose").focus();
}

async function request(url, options) {
  const response = await fetch(url, options);
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.message || "The request could not be completed. Try again.");
  return data;
}

async function upload(file, sample = false) {
  if (activeUpload) return;
  activeUpload = true;
  for (const id of ["choose", "sample", "manual"]) $(id).disabled = true;
  status("upload-status", "Reading the report…");
  try {
    if (sample) {
      const response = await fetch("/samples/cbc-ferritin.pdf");
      if (!response.ok) throw new Error("The sample could not be loaded.");
      file = new File([await response.blob()], "Synthetic CBC and ferritin.pdf", { type: "application/pdf" });
    }
    if (file.size > 8 * 1024 * 1024) throw new Error("Choose a file under 8 MB.");
    const body = new FormData();
    body.append("report", file);
    const extracted = await request("/api/extract", { method: "POST", body });
    startReview(file, extracted);
    status("upload-status");
  } catch (error) {
    status("upload-status", error.message, true);
  } finally {
    $("file").value = "";
    for (const id of ["choose", "sample", "manual"]) $(id).disabled = false;
    activeUpload = false;
  }
}

function decimal(text, label) {
  const value = text.trim();
  if (!value) return null;
  if (!/^\d{1,7}(?:\.\d{1,6})?$/.test(value)) {
    throw new Error("Enter a plain decimal for " + label + ", using a period for the decimal point.");
  }
  return Number(value);
}

function observations() {
  const output = [];
  for (const test of labTests) {
    const fields = formFields.get(test.id);
    const value = decimal(fields.value.value, test.label);
    const lower = decimal(fields.lower.value, test.label + " range low");
    const upper = decimal(fields.upper.value, test.label + " range high");
    const unit = fields.unit.value;
    if (value === null && lower === null && upper === null && !unit) continue;
    if (value === null || !unit) throw new Error("Enter both a value and unit for " + test.label + ".");
    output.push({ test: test.id, value, unit, lower, upper });
  }
  if (!output.length) throw new Error("Enter at least one result to see an explanation.");
  return output;
}

function renderList(id, title, items, url = false) {
  const target = $(id);
  target.replaceChildren();
  target.hidden = !items.length;
  if (!items.length) return;
  const list = node("ul");
  for (const item of items) {
    const li = node("li");
    if (url) {
      const link = node("a", item.title);
      link.href = item.url;
      link.target = "_blank";
      link.rel = "noopener";
      li.append(link);
    } else {
      li.textContent = item;
    }
    list.append(li);
  }
  target.append(node("h3", title), list);
}

function renderExplanation(result, requestedAi) {
  $("result-title").textContent = result.title;
  $("summary").textContent = result.summary;
  const evidence = $("evidence");
  evidence.replaceChildren(node("h3", "Supporting results"));
  for (const entry of result.evidence) {
    const row = node("div", undefined, "evidence-row");
    const text = node("div");
    const test = labTests.find((lab) => lab.id === entry.test);
    text.append(node("strong", test.label));
    if (entry.observation) {
      const {value, unit, lower, upper} = entry.observation;
      const range = lower === null ? "" : " · Reference " + lower + "–" + upper;
      text.append(node("p", value + " " + unit + range));
      const sources = sourceRows.get(test.id)?.sources || [];
      if (sources.length) {
        const details = node("details");
        details.append(node("summary", "Compare with the original extraction"));
        for (const source of sources) details.append(node("pre", "Page " + source.page + "\n" + source.excerpt));
        text.append(details);
      }
    }
    const tag = node("span", stateLabels[entry.state], "status-tag");
    tag.classList.toggle("flag", ["LOW", "HIGH"].includes(entry.state));
    row.append(text, tag);
    evidence.append(row);
  }
  renderList("causes", "Possible explanations to discuss", result.causes);
  renderList("questions", "Questions for your clinician", result.questions);
  renderList("reading", "Further reading", result.sources, true);
  $("ai-note").hidden = !requestedAi;
  $("ai-note").textContent = result.aiUsed ? "AI prioritized the order of the questions."
    : "Questions are shown in their default order.";
  $("result").hidden = false;
  progress(3);
  $("result-title").focus();
}

$("choose").addEventListener("click", () => $("file").click());
$("file").addEventListener("change", (event) => {
  if (event.target.files[0]) upload(event.target.files[0]);
});
$("sample").addEventListener("click", () => upload(null, true));
$("manual").addEventListener("click", () => startReview());
$("reset").addEventListener("click", reset);
$("dropzone").addEventListener("dragover", (event) => {
  event.preventDefault();
  $("dropzone").classList.add("drag");
});
$("dropzone").addEventListener("dragleave", () => $("dropzone").classList.remove("drag"));
$("dropzone").addEventListener("drop", (event) => {
  event.preventDefault();
  $("dropzone").classList.remove("drag");
  if (event.dataTransfer.files.length !== 1) {
    status("upload-status", "Drop one report file at a time.", true);
    return;
  }
  upload(event.dataTransfer.files[0]);
});
$("review-form").addEventListener("input", (event) => {
  if (event.target !== $("confirmed") && event.target !== $("use-ai")) $("confirmed").checked = false;
  $("result").hidden = true;
  status("analysis-status");
  progress(2);
});
$("review-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const controls = [...$("review-form").querySelectorAll("input, select, button"), $("reset")];
  const useAi = $("use-ai").checked;
  try {
    const body = JSON.stringify({ reviewed: $("confirmed").checked, useAi, observations: observations() });
    controls.forEach((control) => { control.disabled = true; });
    $("result").hidden = true;
    progress(2);
    status("analysis-status", "Analyzing reviewed values…");
    const result = await request("/api/analyze", {
      method: "POST", headers: { "Content-Type": "application/json" }, body,
    });
    status("analysis-status");
    renderExplanation(result, useAi);
  } catch (error) {
    status("analysis-status", error.message, true);
  } finally {
    controls.forEach((control) => { control.disabled = false; });
  }
});
request("/api/capabilities").then(({aiAvailable}) => {
  $("ai-option").hidden = !aiAvailable;
}).catch(() => {});
