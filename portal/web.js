// Keep the DOM nodes for upstream event listeners, hide unavailable device controls.
(() => {
  const hide = node => node?.classList.add("portal-unavailable");
  const style = document.createElement("style");
  style.textContent = ".portal-unavailable {display:none!important}";
  document.head.append(style);
  document.querySelectorAll(`
    #badgeOtaUpdate, #otaCard, #zigbeeCard, #haLocalCard, #btnOpenWizard,
    #btnSmartOpenWizard, #btnActivateIme, #btnStartupShow, #btnRebootStation,
    #badgeAgentMode, #miscRepairModal, [data-target="ringModes"],
    [data-tab="remote"], [data-goto="remote"], #tab-remote
  `).forEach(hide);
  for (const [parent, ids] of [
    [".card", ["ringModes", "fb5StatusBanner", "otaVersionBadge"]],
    [".form-row", ["audioRoutes", "captureMode", "startupVolume", "startupMaxVolume",
      "astAgentMode", "sysDnsChoice", "mqttZbMirror", "mqttZbPairing"]],
    ["details", ["wooferVol", "actShort", "wifiAdbEnabled"]]
  ]) {
    for (const id of ids) hide(document.getElementById(id)?.closest(parent));
  }
  const note = document.querySelector("#mqttZbMirror")?.closest(".form-row")?.nextElementSibling;
  if (note?.classList.contains("hint")) hide(note);
})();
