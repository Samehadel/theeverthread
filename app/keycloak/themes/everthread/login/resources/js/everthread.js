document.addEventListener("DOMContentLoaded", () => {
  const form = document.getElementById("kc-form-login");
  if (!form) return;

  const registrationLink = document.querySelector("#kc-registration a[href]");
  const header = document.getElementById("kc-header-wrapper");
  if (registrationLink && header) {
    const headerLink = registrationLink.cloneNode(true);
    headerLink.classList.add("everthread-header-signup");
    header.append(headerLink);
  }

  for (const field of form.querySelectorAll('input[id][aria-invalid="true"]')) {
    const message = field.closest(".pf-v5-c-form__group")?.querySelector(".kc-feedback-text");
    if (!message) continue;

    message.id ||= field.id + "-feedback";
    const descriptions = new Set((field.getAttribute("aria-describedby") || "").split(/\s+/).filter(Boolean));
    descriptions.add(message.id);
    field.setAttribute("aria-describedby", [...descriptions].join(" "));
  }
}, { once: true });
