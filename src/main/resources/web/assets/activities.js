import { $, api, node, notice, report, busy, button, empty, confirmAction, closeAccountMenu } from './common.js';

const times = ['registrationOpensAt', 'registrationClosesAt', 'startsAt', 'endsAt'];
const timeIds = ['registration-opens', 'registration-closes', 'activity-starts', 'activity-ends'];
let memberships = [], activeView = 'published', draft = null, reviewing = null, reloadAll;
let selectedClub = null, publishedActivities = [], managedActivities = [], pendingReviews = [];
let currentUser = null, registrationAvailability = new Map(), myRegistrations = [];
let loadRevision = 0, sessionRevision = 0;
const pendingRegistrations = new Set();
const statusLabel = status => ({ DRAFT:'Draft', PENDING_REVIEW:'Pending review', CHANGES_REQUESTED:'Changes requested', REJECTED:'Rejected', APPROVED:'Approved' })[status];
const dateText = value => new Intl.DateTimeFormat(undefined, { dateStyle:'medium', timeStyle:'short' }).format(new Date(value));
const viewIds = ['published', 'clubs', 'mine', 'profile'];

function showView(view, focusHeading = false) {
  activeView = view;
  if (view === 'published') renderPublished(publishedActivities);
  if (view === 'mine') renderMine();
  viewIds.forEach(id => {
    $(`${id}-view`).hidden = id !== view;
    $(`nav-${id}`).setAttribute('aria-pressed', String(id === view));
  });
  if (focusHeading) $(`${view}-view`).querySelector('h1')?.focus({preventScroll:true});
}
export function resetActivityViews() {
  memberships = []; draft = null; reviewing = null;
  selectedClub = null; publishedActivities = []; managedActivities = []; pendingReviews = [];
  currentUser = null; registrationAvailability = new Map(); myRegistrations = [];
  pendingRegistrations.clear(); loadRevision++; sessionRevision++;
  $('management').hidden = true; $('my-clubs-overview').hidden = false;
  $('activity-dialog').close(); $('activity-detail-dialog').close();
  ['activity-list','organise-list','review-list','mine-list'].forEach(id => $(id).replaceChildren());
  $('mine-empty').hidden = true;
  showView('published');
}
export async function loadActivityViews(roles, user) {
  if (currentUser && currentUser.id !== user.id) resetActivityViews();
  currentUser = user;
  memberships = roles;
  const revision = ++loadRevision;
  const organise = roles.some(role => role.role === 'ORGANISER');
  const review = roles.some(role => role.role === 'REVIEWER');
  const [published, managed, pending, availability, registrations] = await Promise.all([
    api('/api/v1/activities'), organise ? api('/api/v1/activities/managed') : [], review ? api('/api/v1/reviews/pending') : [],
    api('/api/v1/registrations/availability'), api('/api/v1/registrations/me'),
  ]);
  // A slower response must not replace newer data or a different account's list.
  if (revision !== loadRevision || currentUser?.id !== user.id) return;
  publishedActivities = published; managedActivities = managed; pendingReviews = pending;
  registrationAvailability = new Map(availability.map(item => [item.activityId, item]));
  myRegistrations = registrations;
  if (selectedClub && !roles.some(role => role.clubId === selectedClub.id)) {
    selectedClub = null;
    $('activity-dialog').close(); $('activity-detail-dialog').close();
  }
  renderClubWorkspace(); renderParticipation(); showView(activeView);
}

async function navigate(view) {
  if (view === 'clubs') { selectedClub = null; renderClubWorkspace(); }
  closeAccountMenu(); notice(); showView(view, true);
  // Navigating back to either list also refreshes places taken by other people.
  if (view === 'published' || view === 'mine') await reloadAll();
}

export async function openClubManagement(clubId) {
  await reloadAll();
  // Check current server permissions before entering this club's workspace.
  const access = await api(`/api/v1/clubs/${clubId}/management`);
  selectedClub = access.club;
  renderClubWorkspace(); showView('clubs');
  $('management').focus(); notice();
}
function renderClubWorkspace() {
  $('my-clubs-overview').hidden = Boolean(selectedClub);
  $('management').hidden = !selectedClub;
  if (!selectedClub) return;
  const roles = memberships.filter(role => role.clubId === selectedClub.id).map(role => role.role);
  $('management-name').textContent = selectedClub.name;
  $('management-description').textContent = selectedClub.description || 'Manage activities and reviews for this club.';
  $('management-role').replaceChildren(...roles.map(role => node('span', role === 'ORGANISER' ? 'Organiser' : 'Reviewer', 'badge')));
  $('organise-view').hidden = !roles.includes('ORGANISER');
  $('reviews-view').hidden = !roles.includes('REVIEWER');
  renderManaged(managedActivities.filter(activity => activity.clubId === selectedClub.id));
  renderReviews(pendingReviews.filter(item => item.clubId === selectedClub.id));
}

function activityRow(details, clubName, status) {
  const row = node('article', '', 'club-row');
  const content = node('div', '', 'content');
  content.append(node('span', clubName, 'eyebrow activity-club'), node('h3', details.title));
  content.append(node('p', `${dateText(details.startsAt)} · ${details.location}`, 'muted'));
  if (status) content.append(node('span', statusLabel(status), 'badge'));
  row.append(content);
  return {row, content};
}
function eventCard(activity) {
  const details = activity.details, start = new Date(details.startsAt);
  const row = node('article', '', 'event-card');
  row.dataset.activityId = String(activity.id);
  row.setAttribute('aria-label', details.title);
  const date = node('div', '', 'event-date'); date.setAttribute('aria-hidden', 'true');
  date.append(node('span', new Intl.DateTimeFormat('en', {month:'short'}).format(start)), node('strong', String(start.getDate())));
  const content = node('div', '', 'event-content');
  content.append(node('p', activity.clubName, 'event-club'), node('h3', details.title));
  content.append(node('p', dateText(details.startsAt), 'event-meta'), node('p', details.location, 'event-meta'));
  content.append(node('p', details.description, 'event-description'));
  const full = node('details', '', 'event-full-details');
  full.append(node('summary', 'View full details'), detailBlock(details, activity.clubName));
  content.append(full); row.append(date, content);
  return {row, content};
}
function registrationStatus(activity, state) {
  const now = Date.now(), details = activity.details;
  if (now >= Date.parse(details.registrationClosesAt)) return 'CLOSED';
  if (now < Date.parse(details.registrationOpensAt)) return 'NOT_OPEN';
  return state?.status || 'UNAVAILABLE';
}
function canWithdraw(registration) {
  return registration.canWithdraw && Date.now() < Date.parse(registration.activity.details.registrationClosesAt);
}
function renderParticipation() {
  renderPublished(publishedActivities);
  renderMine();
}
function renderPublished(activities) {
  const available = activities.filter(activity => Date.parse(activity.details.registrationClosesAt) > Date.now());
  $('activity-count').textContent = `${available.length} ${available.length === 1 ? 'activity' : 'activities'}`;
  $('activity-list').replaceChildren();
  if (!available.length) $('activity-list').append(empty('No upcoming activities yet', 'Check back for upcoming activities.'));
  available.forEach(activity => {
    const {row, content} = eventCard(activity);
    const state = registrationAvailability.get(activity.id), status = registrationStatus(activity, state);
    const bar = node('div', '', 'registration-bar');
    const summary = node('div', '', 'registration-summary');
    const count = node('p', '', 'registration-count');
    count.append(node('strong', `${state?.registeredCount ?? '—'} / ${activity.details.capacity}`), document.createTextNode(' registered'));
    summary.append(count);
    if (status === 'NOT_OPEN') summary.append(node('p', `Opens ${dateText(activity.details.registrationOpensAt)}`, 'registration-deadline'));
    else summary.append(node('p', `Closes ${dateText(activity.details.registrationClosesAt)}`, 'registration-deadline'));
    const actions = node('div', '', 'registration-actions');
    if (state?.registrationId != null) {
      actions.append(node('span', 'Registered', 'registration-badge'), button('My activities', () => navigate('mine')));
    } else if (currentUser?.accountType === 'STUDENT') {
      const labels = {NOT_OPEN:'Not open yet', FULL:'Fully booked', CLOSED:'Registration closed', UNAVAILABLE:'Unavailable'};
      const label = status === 'OPEN' ? 'Register' : labels[status] || 'Unavailable';
      const register = button(pendingRegistrations.has(activity.id) ? 'Registering…' : label, () => registerActivity(activity), 'primary compact');
      register.disabled = pendingRegistrations.has(activity.id) || !state?.canRegister || status !== 'OPEN';
      actions.append(register);
    } else if (status === 'FULL') actions.append(node('span', 'Fully booked', 'registration-badge'));
    bar.append(summary, actions); content.append(bar);
    $('activity-list').append(row);
  });
}
function renderMine() {
  $('mine-list').replaceChildren();
  $('mine-empty').hidden = myRegistrations.length > 0;
  myRegistrations.forEach(registration => {
    const {row, content} = eventCard(registration.activity);
    const bar = node('div', '', 'registration-bar');
    const summary = node('div', '', 'registration-summary');
    summary.append(node('span', 'Registered', 'registration-badge'));
    if (!canWithdraw(registration)) summary.append(node('p', 'Registration closed', 'registration-deadline'));
    const actions = node('div', '', 'registration-actions');
    const withdraw = button(pendingRegistrations.has(registration.activity.id) ? 'Withdrawing…' : 'Withdraw', () => withdrawRegistration(registration));
    withdraw.disabled = pendingRegistrations.has(registration.activity.id) || !canWithdraw(registration);
    actions.append(withdraw); bar.append(summary, actions); content.append(bar);
    $('mine-list').append(row);
  });
}
function rememberRegistration(registration) {
  const activity = registration.activity, previous = registrationAvailability.get(activity.id);
  myRegistrations = [registration, ...myRegistrations.filter(item => item.activity.id !== activity.id)];
  const registeredCount = (previous?.registeredCount ?? 0) + (previous?.registrationId == null ? 1 : 0);
  const remainingPlaces = Math.max(0, activity.details.capacity - registeredCount);
  registrationAvailability.set(activity.id, {
    ...previous, activityId:activity.id, registeredCount, remainingPlaces,
    status:remainingPlaces ? 'OPEN' : 'FULL', registrationId:registration.id,
    canRegister:false, canWithdraw:registration.canWithdraw,
  });
}
function forgetRegistration(registration) {
  const activityId = registration.activity.id, previous = registrationAvailability.get(activityId);
  myRegistrations = myRegistrations.filter(item => item.id !== registration.id);
  if (!previous) return;
  const registeredCount = Math.max(0, previous.registeredCount - (previous.registrationId === registration.id ? 1 : 0));
  const remainingPlaces = Math.max(0, registration.activity.details.capacity - registeredCount);
  const status = registrationStatus(registration.activity, {...previous, status:remainingPlaces ? 'OPEN' : 'FULL'});
  registrationAvailability.set(activityId, {
    ...previous, registeredCount, remainingPlaces, status, registrationId:null,
    canRegister:currentUser?.accountType === 'STUDENT' && status === 'OPEN', canWithdraw:false,
  });
}
async function changeRegistration(activityId, write, update, successMessage) {
  if (pendingRegistrations.has(activityId)) return;
  const session = sessionRevision;
  pendingRegistrations.add(activityId); renderParticipation();
  try {
    const result = await write();
    if (session !== sessionRevision) return;
    update(result); renderParticipation();
    // Preserve the confirmed write even if the subsequent refresh cannot connect.
    try { await reloadAll(); notice(successMessage); }
    catch (error) {
      if (error.status === 401) report(error);
      else notice(`${successMessage} Could not refresh the list. Use Refresh data to try again.`);
    }
  } catch (error) {
    if (session !== sessionRevision) return;
    // A conflict may mean the last place was taken or the deadline just passed.
    try { await reloadAll(); } catch { /* Keep the previous list if refresh is unavailable. */ }
    report(error);
  } finally {
    if (session === sessionRevision) {
      pendingRegistrations.delete(activityId); renderParticipation();
    }
  }
}
async function registerActivity(activity) {
  const state = registrationAvailability.get(activity.id);
  if (!state?.canRegister || registrationStatus(activity, state) !== 'OPEN') {
    await reloadAll(); notice('Registration is not available for this activity.'); return;
  }
  await changeRegistration(activity.id, () => api(`/api/v1/activities/${activity.id}/registrations`, 'POST'), rememberRegistration, 'Registered.');
}
async function withdrawRegistration(registration) {
  if (!canWithdraw(registration)) {
    await reloadAll(); notice('Registration has closed.'); return;
  }
  await changeRegistration(registration.activity.id, () => api(`/api/v1/registrations/${registration.id}/withdraw`, 'POST'), () => forgetRegistration(registration), 'Registration withdrawn.');
}
function renderManaged(activities) {
  $('organise-list').replaceChildren();
  if (!activities.length) $('organise-list').append(empty('Create your first activity', 'Save a draft for your club, then submit it for review.'));
  activities.forEach(activity => {
    const version = activity.versions[0];
    const {row, content} = activityRow(version.details, activity.clubName, version.status);
    content.append(node('p', `Version ${version.versionNumber}`, 'small muted'));
    if (version.review) content.append(node('p', `Reviewer feedback: ${version.review.comment || 'Approved.'}`, 'review-feedback'));
    const actions = node('div', '', 'actions activity-actions');
    if (version.status === 'DRAFT') {
      actions.append(button('Edit draft', async () => openDraft(await api(`/api/v1/activities/${activity.id}/workspace`))));
      actions.append(button('Submit for review', async () => {
        if (!await confirmAction('Submit this saved version for review? Its content will be locked while it is reviewed.')) return;
        await api(`/api/v1/activities/${activity.id}/submit`, 'POST', { versionId:version.id, revision:version.revision });
        await reloadAll(); showView('clubs'); notice('Activity submitted. It is now waiting for a reviewer.');
      }, 'primary compact'));
    }
    if (version.status === 'CHANGES_REQUESTED') actions.append(button('Revise activity', async () => {
      const next = await api(`/api/v1/activities/${activity.id}/revisions`, 'POST');
      await reloadAll(); showView('clubs'); openDraft(next);
      notice('A new draft was created. The previous version and reviewer feedback are preserved.');
    }));
    actions.append(button('View history', async () => {
      const fresh = await api(`/api/v1/activities/${activity.id}/workspace`);
      const blocks = fresh.versions.map(version => {
        const block = node('section', '', 'version-history');
        block.append(node('h3', `Version ${version.versionNumber} · ${statusLabel(version.status)}`), detailBlock(version.details, fresh.clubName));
        if (version.submittedAt) block.append(node('p', `Submitted ${dateText(version.submittedAt)}`, 'small muted'));
        if (version.review) block.append(node('p', `Reviewed ${dateText(version.review.reviewedAt)} · ${version.review.comment || 'Approved.'}`, 'review-feedback'));
        return block;
      });
      openDetails('Version history', blocks);
    }));
    row.append(actions); $('organise-list').append(row);
  });
}
function renderReviews(items) {
  $('review-count').textContent = `${items.length} pending`;
  $('review-list').replaceChildren();
  if (!items.length) $('review-list').append(empty('You are all caught up', 'Submitted activities from your assigned clubs will appear here.'));
  items.forEach(item => {
    const {row, content} = activityRow(item.version.details, item.clubName, 'PENDING_REVIEW');
    content.append(node('p', `Version ${item.version.versionNumber}`, 'small muted'));
    row.append(button('Review activity', async () => {
      openDetails(item.version.details.title, [detailBlock(item.version.details, item.clubName)]);
      reviewing = item;
      $('review-form').reset(); $('review-comment').required = false; $('review-form').hidden = false;
    }, 'primary compact'));
    $('review-list').append(row);
  });
}
function detailBlock(details, clubName) {
  const block = node('div', '', 'activity-details');
  block.append(node('p', clubName, 'eyebrow activity-club'), node('p', details.description, 'preserve-lines'));
  const list = node('dl');
  const fields = [ ['Location', details.location], ['Maximum participants', String(details.capacity)],
    ['Registration opens', dateText(details.registrationOpensAt)], ['Registration closes', dateText(details.registrationClosesAt)],
    ['Activity starts', dateText(details.startsAt)], ['Activity ends', dateText(details.endsAt)],
    ['Participation requirements', details.requirements || 'None specified.'] ];
  fields.forEach(([label, value]) => list.append(node('dt', label), node('dd', value)));
  block.append(list); return block;
}
function openDetails(title, blocks) {
  reviewing = null;
  $('activity-detail-title').textContent = title;
  $('activity-detail-content').replaceChildren(...blocks);
  $('review-form').hidden = true; $('review-error').hidden = true;
  $('activity-detail-dialog').showModal();
}
function localInput(iso) {
  const date = new Date(iso), pad = value => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth()+1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
function readTime(id) {
  const local = `${$(`${id}-date`).value}T${$(`${id}-hour`).value}:${$(`${id}-minute`).value}`;
  const date = new Date(local);
  // Reject invalid local times instead of silently shifting them across a clock change.
  if (Number.isNaN(date.getTime()) || localInput(date) !== local) {
    throw new Error('Choose a valid date and time in your browser timezone.');
  }
  return date.toISOString();
}
function openDraft(workspace = null) {
  draft = workspace;
  const version = workspace?.versions[0];
  if (version && version.status !== 'DRAFT') throw new Error('This activity is no longer a draft. Refresh the list.');
  $('activity-form').reset(); $('activity-error').hidden = true; $('activity-save-status').hidden = true;
  $('activity-form-title').textContent = workspace ? `Edit draft · version ${version.versionNumber}` : 'New activity';
  $('activity-club').replaceChildren(new Option('Select a club', ''));
  memberships.filter(role => role.role === 'ORGANISER').forEach(role => $('activity-club').add(new Option(role.clubName, String(role.clubId))));
  $('activity-club').disabled = true;
  if (workspace) {
    $('activity-club').value = String(workspace.clubId);
    ['title', 'description', 'location', 'requirements', 'capacity'].forEach(key => $(`activity-${key}`).value = version.details[key]);
    times.forEach((key,index) => {
      const [date, time] = localInput(version.details[key]).split('T');
      const [hour, minute] = time.split(':');
      $(`${timeIds[index]}-date`).value = date;
      $(`${timeIds[index]}-hour`).value = hour;
      $(`${timeIds[index]}-minute`).value = minute;
    });
  } else $('activity-club').value = String(selectedClub.id);
  $('timezone-note').textContent = `Times use your browser timezone: ${Intl.DateTimeFormat().resolvedOptions().timeZone}.`;
  $('activity-dialog').showModal(); $('activity-title').focus();
}
function dialogError(error, id, dialog) {
  if (error.status === 401 || error.status === 403) { $(dialog).close(); report(error); }
  else { $(id).textContent = error.message; $(id).hidden = false; $(id).scrollIntoView({block:'nearest'}); }
}
export function configureActivities(refreshDashboard) {
  reloadAll = refreshDashboard;
  timeIds.forEach(id => {
    [['hour', 24, 'HH'], ['minute', 60, 'MM']].forEach(([part, count, placeholder]) => {
      const select = $(`${id}-${part}`);
      select.replaceChildren(new Option(placeholder, ''));
      for (let value = 0; value < count; value++) {
        const text = String(value).padStart(2, '0');
        select.add(new Option(text, text));
      }
    });
  });
  viewIds.forEach(id => $(`nav-${id}`).addEventListener('click', event => busy(event.currentTarget, () => navigate(id))));
  $('browse-activities').addEventListener('click', event => busy(event.currentTarget, () => navigate('published')));
  $('back-to-clubs').addEventListener('click', () => { selectedClub = null; renderClubWorkspace(); });
  $('new-activity').addEventListener('click', () => openDraft());
  $('close-activity').addEventListener('click', () => $('activity-dialog').close());
  $('close-detail').addEventListener('click', () => $('activity-detail-dialog').close());
  $('review-outcome').addEventListener('change', () => { $('review-comment').required = $('review-outcome').value !== 'APPROVE'; });
  $('activity-dialog').addEventListener('cancel', event => {
    if ($('activity-form').getAttribute('aria-busy') === 'true') event.preventDefault();
  });
  $('activity-form').addEventListener('input', () => {
    $('activity-save-status').hidden = true;
  });
  $('activity-form').addEventListener('submit', async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (form.getAttribute('aria-busy') === 'true') return;
    const submitForReview = event.submitter?.value === 'submit';
    $('activity-error').hidden = true; $('activity-save-status').hidden = true;
    if (!form.checkValidity()) {
      const field = form.querySelector('input:invalid, select:invalid, textarea:invalid');
      const label = field.getAttribute('aria-label') || field.labels[0].textContent;
      dialogError(new Error(`Check ${label}: ${field.validationMessage}`), 'activity-error', 'activity-dialog');
      field.reportValidity();
      return;
    }
    const formData = Object.fromEntries(new FormData(form));
    const clubId = Number($('activity-club').value);
    const controls = [$('save-draft'), $('submit-draft'), $('close-activity')];
    controls.forEach(control => control.disabled = true);
    form.setAttribute('aria-busy', 'true');
    let saved = false;
    try {
      const details = Object.fromEntries(['title','description','location','requirements'].map(key => [key,formData[key]]));
      details.capacity = Number(formData.capacity);
      times.forEach((key, index) => details[key] = readTime(timeIds[index]));
      if (!times.every((key, index) => index === 0 || Date.parse(details[times[index-1]]) < Date.parse(details[key]))) {
        throw new Error('Times must follow this order: registration opens → registration closes → activity starts → activity ends.');
      }
      // Keep the saved ID and revision, including when submission fails, so retry edits this draft.
      if (draft) {
        const version = draft.versions[0];
        draft = await api(`/api/v1/activities/${draft.id}/draft`, 'PUT', {versionId:version.id, revision:version.revision, details});
      } else draft = await api('/api/v1/activities', 'POST', {clubId, details});
      saved = true;
      $('activity-club').disabled = true;
      $('activity-form-title').textContent = `Edit draft · version ${draft.versions[0].versionNumber}`;
      if (submitForReview) {
        const version = draft.versions[0];
        await api(`/api/v1/activities/${draft.id}/submit`, 'POST', {versionId:version.id, revision:version.revision});
        $('activity-dialog').close();
      } else {
        $('activity-save-status').textContent = 'Draft saved. Reviewers cannot see it yet. Choose “Save and submit for review” when ready.';
        $('activity-save-status').hidden = false;
        $('activity-save-status').scrollIntoView({block:'end'});
      }
      // Refresh errors must not be mistaken for a failed save or submission.
      try { await reloadAll(); showView('clubs'); notice(submitForReview ? 'Activity submitted. It is now pending review.' : 'Draft saved. It has not been submitted for review.'); }
      catch (error) { notice(`${submitForReview ? 'Activity submitted.' : 'Draft saved.'} Could not refresh the list: ${error.message}`); }
    } catch (error) {
      if (saved && submitForReview) error.message = `Draft saved, but not submitted: ${error.message}`;
      dialogError(error, 'activity-error', 'activity-dialog');
    } finally {
      controls.forEach(control => control.disabled = false);
      form.removeAttribute('aria-busy');
    }
  });
  $('review-form').addEventListener('submit', event => {
    event.preventDefault();
    const request = Object.fromEntries(new FormData(event.currentTarget));
    busy(event.submitter, async () => {
      const action = {APPROVE:'Approve and publish', REQUEST_CHANGES:'Request changes to', REJECT:'Reject'}[request.decision];
      if (!await confirmAction(`${action} this version? The decision cannot be replaced by a later review.`)) return;
      await api(`/api/v1/reviews/${reviewing.version.id}/decision`, 'POST', request);
      $('activity-detail-dialog').close(); await reloadAll(); showView('clubs');
      notice(request.decision === 'APPROVE' ? 'Activity approved and published. Students can now view it.' : 'Decision saved. The organiser can view your feedback.');
    }, error => dialogError(error, 'review-error', 'activity-detail-dialog'));
  });
}
