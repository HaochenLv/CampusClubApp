export const $ = (id) => document.getElementById(id);
export class ApiError extends Error {
  constructor(message, status) { super(message); this.status = status; }
}
export async function api(path, method = 'GET', body) {
  let response;
  try {
    response = await fetch(path, {
      method, credentials: 'same-origin', cache: 'no-store',
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch { throw new ApiError('Unable to connect. Check that the server is running, then try again.', 0); }
  if (response.status === 204) return null;
  const data = await response.json().catch(() => null);
  if (!response.ok) throw new ApiError(data?.error || `Request failed (${response.status}). Please try again.`, response.status);
  return data;
}
// Use textContent for server data so names and descriptions are never interpreted as HTML.
export function node(tag, text = '', className = '') {
  const element = document.createElement(tag);
  element.textContent = text;
  if (className) element.className = className;
  return element;
}
const noticeDuration = 4500;
let noticeTimer, noticeStartedAt, noticeRemaining;
let toast, toastMessage, noticeReturnFocus, noticeHovered = false, noticeFocused = false;

function pauseNotice() {
  if (noticeTimer === undefined) return;
  clearTimeout(noticeTimer);
  noticeTimer = undefined;
  noticeRemaining = Math.max(0, noticeRemaining - (performance.now() - noticeStartedAt));
}
function resumeNotice() {
  if (toast.hidden || noticeHovered || noticeFocused || noticeTimer !== undefined) return;
  noticeStartedAt = performance.now();
  noticeTimer = setTimeout(() => hideNotice(), noticeRemaining);
}
function hideNotice(restoreFocus = false) {
  pauseNotice();
  const returnFocus = restoreFocus && toast.contains(document.activeElement) && noticeReturnFocus?.isConnected;
  toast.hidden = true;
  toastMessage.textContent = '';
  if (returnFocus) noticeReturnFocus.focus({preventScroll:true});
}
function configureNotice() {
  toast = $('notice');
  toastMessage = node('p', '', 'toast-message');
  const close = node('button', '×', 'toast-close');
  close.type = 'button';
  close.setAttribute('aria-label', 'Close notification');
  close.addEventListener('click', () => hideNotice(true));
  toast.replaceChildren(toastMessage, close);
  // Leave enough reading time when the pointer or keyboard focus is on the notice.
  toast.addEventListener('pointerenter', () => { noticeHovered = true; pauseNotice(); });
  toast.addEventListener('pointerleave', () => { noticeHovered = false; resumeNotice(); });
  toast.addEventListener('focusin', () => { noticeFocused = true; pauseNotice(); });
  toast.addEventListener('focusout', event => {
    if (!toast.contains(event.relatedTarget)) { noticeFocused = false; resumeNotice(); }
  });
}
export function notice(message = '') {
  if (!toast) configureNotice();
  pauseNotice();
  if (!message) { hideNotice(); return; }
  if (!toast.contains(document.activeElement)) noticeReturnFocus = document.activeElement;
  toastMessage.textContent = message;
  toast.hidden = false;
  noticeRemaining = noticeDuration;
  noticeHovered = toast.matches(':hover');
  noticeFocused = toast.contains(document.activeElement);
  resumeNotice();
}
export function clearLoginError() {
  $('login-error').hidden = true;
  $('login-error').textContent = '';
  $('password').removeAttribute('aria-invalid');
}
export function showLoginError(error) {
  const message = error.status === 401 ? 'Incorrect account details or password. Please try again.' : error.message;
  $('login-error').textContent = message;
  $('login-error').hidden = false;
  if (error.status === 401) $('password').setAttribute('aria-invalid', 'true');
  // Keep the message beside the form, including when the page is scrolled on mobile.
  $('login-error').scrollIntoView({block:'nearest'});
}
export function showSession(signedIn) {
  if (!signedIn) {
    document.querySelectorAll('dialog[open]').forEach(dialog => dialog.close());
    document.dispatchEvent(new Event('campus-signed-out'));
  }
  clearLoginError();
  $('password').type = 'password';
  $('toggle-password').textContent = 'Show';
  $('toggle-password').setAttribute('aria-label', 'Show password');
  $('toggle-password').setAttribute('aria-pressed', 'false');
  closeAccountMenu();
  document.body.classList.toggle('signed-in', signedIn);
  for (const id of ['primary-navigation', 'account-navigation']) {
    if ($(id)) $(id).hidden = !signedIn;
  }
  $('login-view').hidden = signedIn;
  $('dashboard').hidden = !signedIn;
  $('logout').hidden = !signedIn;
  $('retry').hidden = true;
  if ($('identity')) $('identity').hidden = !signedIn;
}
export function closeAccountMenu(restoreFocus = false) {
  const panel = $('account-panel'), trigger = $('account-trigger');
  if (!panel) return;
  panel.hidden = true; trigger.setAttribute('aria-expanded', 'false');
  if (restoreFocus) trigger.focus();
}
export function configureLoginControls() {
  $('toggle-password').addEventListener('click', () => {
    const reveal = $('password').type === 'password';
    $('password').type = reveal ? 'text' : 'password';
    $('toggle-password').textContent = reveal ? 'Hide' : 'Show';
    $('toggle-password').setAttribute('aria-label', reveal ? 'Hide password' : 'Show password');
    $('toggle-password').setAttribute('aria-pressed', String(reveal));
  });
  $('login-form').addEventListener('input', clearLoginError);
}
export function report(error) {
  if (error.status === 401) {
    showSession(false);
    notice('Your session has ended. Please sign in again.');
  } else notice(error.message);
}
let activeActions = 0, actionRevision = 0;
export async function busy(button, work, onError = report) {
  activeActions++; actionRevision++;
  button.disabled = true;
  try { await work(); } catch (error) { onError(error); } finally {
    button.disabled = false;
    activeActions--;
  }
}
export const sameData = (previous, next) => JSON.stringify(previous) === JSON.stringify(next);

export function configureAutoRefresh(refresh) {
  let running = false;
  const ready = () => !document.hidden && document.body.classList.contains('signed-in')
    && activeActions === 0 && !document.querySelector('dialog[open]');
  async function update() {
    if (running || !ready()) return;
    running = true;
    const revision = actionRevision;
    const canApply = () => revision === actionRevision && ready();
    try { await refresh(canApply); }
    catch (error) { if (error.status === 401 && canApply()) report(error); }
    finally { running = false; }
  }
  window.setInterval(update, 10_000);
  document.addEventListener('visibilitychange', update);
  window.addEventListener('focus', update);
}
export function button(label, action, className = 'secondary compact') {
  const element = node('button', label, className);
  element.type = 'button';
  element.addEventListener('click', () => busy(element, action));
  return element;
}
export function announcementCard(entry, publishedAt, onDelete) {
  const article = node('article', '', 'announcement-card');
  const heading = node('div', '', 'announcement-heading');
  heading.append(node('h2', entry.title));
  if (onDelete) {
    const remove = button('Delete', async () => {
      if (await confirmAction(`Delete “${entry.title}”?`)) await onDelete();
    });
    remove.setAttribute('aria-label', `Delete ${entry.title}`);
    heading.append(remove);
  }
  article.append(heading, node('p', `${entry.clubName} · ${publishedAt}`, 'small muted'),
    node('p', entry.body, 'preserve-lines'));
  return article;
}
export function empty(title, message) {
  const element = node('div', '', 'empty');
  element.append(node('h3', title), node('p', message));
  return element;
}
export function fillUsers(select, users) {
  select.replaceChildren(new Option('Select a person', ''));
  users.forEach(user => select.add(new Option(`${user.fullName} · ${user.campusNumber} · ${user.accountType.toLowerCase()}`, String(user.id))));
}

export function confirmAction(message) {
  // An in-page dialog keeps confirmation accessible without blocking browser execution.
  return new Promise(resolve => {
    const dialog = node('dialog');
    const title = node('h2', 'Confirm change'); title.id = 'confirmation-title';
    dialog.setAttribute('aria-labelledby', title.id);
    const actions = node('div', '', 'actions');
    let confirmed = false;
    const finish = value => { confirmed = value; dialog.close(); };
    dialog.addEventListener('close', () => { dialog.remove(); resolve(confirmed); }, {once:true});
    actions.append(button('Cancel', () => finish(false)), button('Confirm', () => finish(true), 'primary'));
    dialog.append(title, node('p', message), actions);
    dialog.addEventListener('cancel', event => { event.preventDefault(); finish(false); });
    document.body.append(dialog); dialog.showModal();
  });
}

export function confirmActivityDeletion(title) {
  return confirmReason('Delete activity', `Remove “${title}” from the activity lists? Students with bookings will be notified if the activity is still running or upcoming.`,
    {maxLength:2000, confirmLabel:'Delete activity'});
}

// The confirmation carries the exact account/activity the person reviewed.
export function confirmReason(title, message, {confirmText, maxLength = 1000, confirmLabel = 'Confirm'} = {}) {
  return new Promise(resolve => {
    const dialog = node('dialog');
    const heading = node('h2', title);
    heading.id = 'reason-title';
    dialog.setAttribute('aria-labelledby', heading.id);
    const form = node('form');
    let match = null;
    if (confirmText !== undefined) {
      const label = node('label', `Type “${confirmText}” to confirm`);
      match = node('input'); match.required = true; match.autocomplete = 'off';
      label.append(match); form.append(label);
      match.addEventListener('input', () => match.setCustomValidity(''));
    }
    const reason = node('textarea');
    reason.required = true; reason.maxLength = maxLength;
    const label = node('label', 'Reason'); label.append(reason);
    const actions = node('div', '', 'actions');
    const submit = node('button', confirmLabel, 'primary'); submit.type = 'submit';
    actions.append(button('Back', () => dialog.close()), submit);
    let answer = null;
    form.append(label, actions);
    form.addEventListener('submit', event => {
      event.preventDefault();
      if (match && match.value.trim() !== confirmText) {
        match.setCustomValidity('Enter the displayed name exactly.'); match.reportValidity(); return;
      }
      if (!reason.value.trim()) {
        reason.setCustomValidity('Enter a reason.'); reason.reportValidity(); return;
      }
      answer = reason.value.trim(); dialog.close();
    });
    reason.addEventListener('input', () => reason.setCustomValidity(''));
    dialog.addEventListener('close', () => { dialog.remove(); resolve(answer); }, {once:true});
    dialog.append(heading, node('p', message), form);
    document.body.append(dialog); dialog.showModal();
  });
}
