import { $, api, node, notice, report, busy, button, announcementCard, empty, confirmAction, confirmReason, confirmActivityDeletion, closeAccountMenu, sameData } from './common.js';

const times = ['registrationOpensAt', 'registrationClosesAt', 'startsAt', 'endsAt'];
const timeIds = ['registration-opens', 'registration-closes', 'activity-starts', 'activity-ends'];
let memberships = [], activeView = 'published', draft = null, reviewing = null, reloadAll;
let selectedClub = null, publishedActivities = [], managedActivities = [], pendingReviews = [];
let currentUser = null, registrationAvailability = new Map(), myRegistrations = [];
let loadRevision = 0, sessionRevision = 0, announcementRevision = 0;
let editingReminder = null;
let shownNotices = [];
let shownAnnouncements = null;
const pendingRegistrations = new Set();
const statusLabel = status => ({ DRAFT:'Draft', PENDING_REVIEW:'Pending review', CHANGES_REQUESTED:'Changes requested', REJECTED:'Rejected', APPROVED:'Approved', INVALIDATED:'Closed' })[status];
const dateTimeFormat = new Intl.DateTimeFormat(document.documentElement.lang, {dateStyle:'medium', timeStyle:'short'});
const monthFormat = new Intl.DateTimeFormat(document.documentElement.lang, {month:'short'});
const dateText = value => value ? dateTimeFormat.format(new Date(value)) : 'Not set';
const viewIds = ['published', 'announcements', 'clubs', 'mine', 'profile'];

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
  editingReminder = null;
  shownNotices = [];
  shownAnnouncements = null;
  $('discovery-filters').reset(); $('notice-history').open = false;
  $('unread-panel').hidden = true;
  ['unread-list','notice-archive','past-list','all-review-list','activity-detail-content','announcement-list'].forEach(id => $(id).replaceChildren());
  selectedClub = null; publishedActivities = []; managedActivities = []; pendingReviews = [];
  currentUser = null; registrationAvailability = new Map(); myRegistrations = [];
  pendingRegistrations.clear(); loadRevision++; sessionRevision++;
  $('management').hidden = true; $('my-clubs-overview').hidden = false;
  ['activity-dialog','activity-detail-dialog','announcement-dialog','reminder-dialog'].forEach(id => $(id).close());
  ['activity-list','organise-list','review-list','mine-list'].forEach(id => $(id).replaceChildren());
  $('mine-empty').hidden = true;
  showView('published');
}
export async function loadActivityViews(roles, user, canApply = null) {
  if (currentUser && currentUser.id !== user.id) resetActivityViews();
  currentUser = user;
  const revision = ++loadRevision;
  const current = () => revision === loadRevision && currentUser?.id === user.id && (!canApply || canApply());
  const organise = roles.some(role => role.role === 'ORGANISER');
  const review = roles.some(role => role.role === 'REVIEWER');
  const [published, managed, pending, availability, registrations, notices] = await Promise.all([
    api('/api/v1/activities'), organise ? api('/api/v1/activities/managed') : [], review ? api('/api/v1/reviews/pending') : [],
    api('/api/v1/registrations/availability'), api('/api/v1/registrations/me'), api('/api/v1/notifications/me?history=true'),
  ]);
  // A slower response must not replace newer data or a different account's list.
  if (!current()) return;
  const clubsChanged = !canApply || !sameData([memberships, managedActivities, pendingReviews], [roles, managed, pending]);
  const placesChanged = !canApply || !sameData([...registrationAvailability.values()], availability);
  const publishedChanged = placesChanged || !sameData(publishedActivities, published);
  const bookingsChanged = placesChanged || !sameData(myRegistrations, registrations);
  memberships = roles;
  publishedActivities = published; managedActivities = managed; pendingReviews = pending;
  registrationAvailability = new Map(availability.map(item => [item.activityId, item]));
  myRegistrations = registrations;
  if (selectedClub && !roles.some(role => role.clubId === selectedClub.id)) {
    selectedClub = null;
    $('activity-dialog').close(); $('activity-detail-dialog').close();
  }
  if (clubsChanged) renderClubWorkspace();
  if (publishedChanged) renderPublished(publishedActivities);
  if (bookingsChanged) renderMine();
  renderNotices(notices);
  if (activeView === 'announcements') await loadAnnouncements(current);
  const link = location.pathname.match(/^\/activities\/(\d+)\/?$/);
  if (link) {
    let activity = published.find(item => String(item.id) === link[1]);
    let unavailable;
    if (!activity) {
      try { activity = await api(`/api/v1/activities/${link[1]}`); }
      catch (error) {
        if (error.status !== 404 && error.status !== 410) throw error;
        unavailable = error;
      }
      if (!current()) return;
    }
    if (activity) {
      const state = registrationAvailability.get(activity.id);
      const {row, content} = eventCard(activity, state);
      const title = activity.details.title;
      if (state?.registrationId) content.append(node('p', 'Registered'));
      else if (state?.canRegister) content.append(button('Register', async () => {
        $('activity-detail-dialog').close(); await registerActivity(activity);
      }, 'primary'));
      else if (state) content.append(node('p', `Registration: ${registrationStatus(activity, state).toLowerCase().replaceAll('_',' ')}`));
      openDetails(title, [row]);
    } else {
      openDetails(unavailable.status === 410 ? 'Activity cancelled' : 'Activity unavailable', [node('p', unavailable.message)]);
    }
    // Keep the shared entry point from reopening after a refresh or account change.
    history.replaceState(history.state, '', '/');
  }
}

async function navigate(view) {
  if (view === 'clubs') { selectedClub = null; renderClubWorkspace(); }
  closeAccountMenu(); notice(); showView(view, true);
  // Navigating back to either list also refreshes places taken by other people.
  if (view === 'published' || view === 'mine' || view === 'clubs') await reloadAll();
  if (view === 'announcements') await loadAnnouncements();
}

async function loadAnnouncements(canApply = null) {
  const session = sessionRevision;
  const revision = ++announcementRevision;
  const list = $('announcement-list');
  const entries = await api('/api/v1/announcements');
  if (session !== sessionRevision || revision !== announcementRevision || (canApply && !canApply())) return;
  const managedClubs = new Set(memberships.filter(role => role.role === 'ORGANISER').map(role => role.clubId));
  const snapshot = [entries, [...managedClubs]];
  if (sameData(shownAnnouncements, snapshot)) return;
  shownAnnouncements = snapshot;
  list.replaceChildren(...entries.map(entry => {
    const remove = managedClubs.has(entry.clubId) ? async () => {
      await api(`/api/v1/clubs/${entry.clubId}/announcements/${entry.id}`, 'DELETE');
      if (session !== sessionRevision) return;
      await loadAnnouncements();
      notice('Announcement deleted.');
    } : undefined;
    return announcementCard(entry, dateText(entry.publishedAt), remove);
  }));
  if (!entries.length) list.append(empty('No announcements yet', 'Published club announcements will appear here.'));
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
  $('all-reviews').hidden = !memberships.some(role => role.role === 'REVIEWER');
  renderReviews(pendingReviews, 'all-review-list');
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

function activityStartTime(startsAt) {
  const line = node('p', '', 'event-meta');
  const value = node(startsAt ? 'time' : 'span', dateText(startsAt));
  if (startsAt) value.dateTime = startsAt;
  line.append(node('span', 'Activity start time', 'event-time-label'), ' ', value);
  return line;
}
function activityRow(details, clubName, status) {
  const row = node('article', '', 'club-row');
  const content = node('div', '', 'content');
  content.append(node('span', clubName, 'eyebrow activity-club'), node('h3', details.title));
  const schedule = activityStartTime(details.startsAt);
  if (details.location) schedule.append(` · ${details.location}`);
  content.append(schedule);
  if (status) content.append(node('span', statusLabel(status), 'badge'));
  row.append(content);
  return {row, content};
}
function eventCard(activity, availability, expanded = false) {
  const details = activity.details, start = new Date(details.startsAt);
  const row = node('article', '', 'event-card');
  row.dataset.activityId = String(activity.id);
  row.setAttribute('aria-label', details.title);
  const date = node('div', '', 'event-date'); date.setAttribute('aria-hidden', 'true');
  date.append(node('span', monthFormat.format(start)), node('strong', String(start.getDate())));
  const content = node('div', '', 'event-content');
  content.append(node('p', activity.clubName, 'event-club'), node('h3', details.title));
  content.append(activityStartTime(details.startsAt), node('p', details.location, 'event-meta'));
  content.append(node('p', details.description, 'event-description'));
  if (availability) {
    const count = node('p', '', 'registration-count');
    count.append(node('strong', `${availability.registeredCount} / ${details.capacity}`), ' registered');
    content.append(count);
  }
  const full = node('details', '', 'event-full-details');
  full.open = expanded;
  full.append(node('summary', 'View full details'), detailBlock(details, activity.clubName));
  content.append(full);
  row.append(date, content);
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
function expandedCards(list, key) {
  return new Set([...$(list).querySelectorAll('.event-full-details[open]')]
    .map(detail => detail.closest('article').dataset[key]));
}
function matchesActivityTitle(title, query) {
  const name = title.normalize().toLocaleLowerCase();
  let nextIndex = 0;
  for (const character of query) {
    const index = name.indexOf(character, nextIndex);
    if (index === -1) return false;
    nextIndex = index + character.length;
  }
  return true;
}
function renderPublished(activities) {
  const keyword = $('search-activities').value.normalize().toLocaleLowerCase().replace(/\s+/gu, '');
  const available = activities.filter(({details}) => {
    if (Date.parse(details.registrationClosesAt) <= Date.now()) return false;
    return matchesActivityTitle(details.title, keyword);
  });
  $('activity-count').textContent = `${available.length} ${available.length === 1 ? 'activity' : 'activities'}`;
  const expanded = expandedCards('activity-list', 'activityId');
  $('activity-list').replaceChildren();
  if (!available.length) $('activity-list').append(keyword
    ? empty('No matching activities', 'Try another keyword or clear your search.')
    : empty('No upcoming activities yet', 'Check back for upcoming activities.'));
  available.forEach(activity => {
    const state = registrationAvailability.get(activity.id), status = registrationStatus(activity, state);
    const {row, content} = eventCard(activity, state, expanded.has(String(activity.id)));
    const actions = node('div', '', 'registration-actions');
    if (status === 'NOT_OPEN') actions.append(node('span', `Opens ${dateText(activity.details.registrationOpensAt)}`, 'registration-deadline'));
    if (state?.registrationId != null) {
      actions.append(node('span', 'Registered', 'registration-badge'));
    } else if (currentUser?.accountType === 'STUDENT') {
      const labels = {NOT_OPEN:'Not open yet', FULL:'Fully booked', CLOSED:'Registration closed', UNAVAILABLE:'Unavailable'};
      const label = status === 'OPEN' ? 'Register' : labels[status] || 'Unavailable';
      const register = button(pendingRegistrations.has(activity.id) ? 'Registering…' : label, () => registerActivity(activity), 'primary compact');
      register.disabled = pendingRegistrations.has(activity.id) || !state?.canRegister || status !== 'OPEN';
      actions.append(register);
    } else if (status === 'FULL') actions.append(node('span', 'Fully booked', 'registration-badge'));
    if (actions.childElementCount) content.append(actions);
    $('activity-list').append(row);
  });
}
function renderMine() {
  const expandedActive = expandedCards('mine-list', 'bookingId');
  const expandedPast = expandedCards('past-list', 'bookingId');
  $('mine-list').replaceChildren();
  $('past-list').replaceChildren();
  const active = myRegistrations.filter(item => !item.status || item.status === 'REGISTERED');
  const past = myRegistrations.filter(item => item.status && item.status !== 'REGISTERED');
  $('mine-empty').hidden = active.length > 0 || past.length > 0;
  $('past-bookings').hidden = past.length === 0;
  past.forEach(item => {
    const {row, content} = eventCard(item.activity, null, expandedPast.has(String(item.id)) || expandedActive.has(String(item.id)));
    row.dataset.bookingId = String(item.id);
    const message = item.status === 'CANCELLED' ? `Cancelled · ${item.cancelReason}` : `Round ${item.round || 1} ended · Register again to take part.`;
    content.append(node('p', message, 'review-feedback'));
    $('past-list').append(row);
  });
  active.forEach(registration => {
    const {row, content} = eventCard(registration.activity, registrationAvailability.get(registration.activity.id), expandedActive.has(String(registration.id)));
    row.dataset.bookingId = String(registration.id);
    const bar = node('div', '', 'registration-bar');
    const summary = node('div', '', 'registration-summary');
    summary.append(node('span', Date.now() >= Date.parse(registration.activity.details.endsAt) ? 'Registered · Activity completed' : 'Registered', 'registration-badge'));
    if (!canWithdraw(registration)) summary.append(node('p', 'Registration closed', 'registration-deadline'));
    if (registration.remindAt) summary.append(node('p', `Reminder set for ${dateText(registration.remindAt)}`, 'registration-deadline'));
    const actions = node('div', '', 'registration-actions');
    if (registration.remindAt || Date.parse(registration.activity.details.startsAt) > nextReminderMinute()) {
      actions.append(button(registration.remindAt ? 'Change reminder' : 'Set reminder', () => openReminder(registration)));
    }
    const withdraw = button(pendingRegistrations.has(registration.activity.id) ? 'Withdrawing…' : 'Withdraw', () => withdrawRegistration(registration));
    withdraw.disabled = pendingRegistrations.has(registration.activity.id) || !canWithdraw(registration);
    actions.append(withdraw); bar.append(summary, actions); content.append(bar);
    $('mine-list').append(row);
  });
}
const nextReminderMinute = () => (Math.floor(Date.now() / 60_000) + 1) * 60_000;
function openReminder(registration) {
  editingReminder = registration;
  const start = Date.parse(registration.activity.details.startsAt);
  const earliest = nextReminderMinute();
  const latest = (Math.ceil(start / 60_000) - 1) * 60_000;
  const time = $('reminder-time');
  time.min = localInput(earliest);
  time.max = localInput(latest);
  time.value = registration.remindAt ? localInput(registration.remindAt)
    : localInput(Math.max(earliest, Math.min(latest, start - 3_600_000)));
  $('reminder-activity').textContent = registration.activity.details.title;
  $('reminder-error').hidden = true;
  $('remove-reminder').hidden = !registration.remindAt;
  $('reminder-dialog').showModal();
  time.focus();
}
async function changeReminder(remindAt) {
  const form = $('reminder-form');
  if (!editingReminder || form.getAttribute('aria-busy') === 'true') return;
  const {id} = editingReminder;
  const session = sessionRevision;
  const controls = [$('save-reminder'), $('remove-reminder'), $('close-reminder')];
  form.setAttribute('aria-busy', 'true');
  controls.forEach(control => { control.disabled = true; });
  $('reminder-error').hidden = true;
  try {
    const result = await api(`/api/v1/registrations/${id}/reminder`, 'PUT', {remindAt});
    if (session !== sessionRevision) return;
    myRegistrations = myRegistrations.map(item => item.id === id ? {...item, remindAt:result.remindAt} : item);
    $('reminder-dialog').close();
    renderMine();
    notice(result.remindAt ? 'Reminder saved.' : 'Reminder removed.');
  } catch (error) {
    if (session === sessionRevision) dialogError(error, 'reminder-error', 'reminder-dialog');
  } finally {
    controls.forEach(control => { control.disabled = false; });
    form.removeAttribute('aria-busy');
  }
}

function rememberRegistration(registration) {
  const activity = registration.activity, previous = registrationAvailability.get(activity.id);
  myRegistrations = [registration, ...myRegistrations.filter(item => item.id !== registration.id)]
    .sort((a,b) => Date.parse(a.activity.details.startsAt) - Date.parse(b.activity.details.startsAt));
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
  await changeRegistration(activity.id, () => api(`/api/v1/activities/${activity.id}/registrations?version=${activity.versionId}`, 'POST'), rememberRegistration, 'Registered.');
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
    const published = activity.versions.find(item => item.id === activity.publishedVersionId);
    if (activity.cancelReason) content.append(node('p', `Cancelled · ${activity.cancelReason}`, 'review-feedback'));
    if (version.invalidReason) content.append(node('p', version.invalidReason, 'review-feedback'));
    if (published) {
      actions.append(button('Participant list', () => showRoster(activity.id, published.details.title)));
      if (!activity.cancelReason && Date.parse(published.details.endsAt) > Date.now()) {
        if (['APPROVED','REJECTED','INVALIDATED'].includes(version.status) && Date.parse(published.details.startsAt) > Date.now()) {
          actions.append(button('Propose changes', async () => {
            const next = await api(`/api/v1/activities/${activity.id}/edits`, 'POST');
            await reloadAll(); openDraft(next);
          }));
        }
        actions.append(button('Cancel activity', async () => {
          const reason = await confirmReason('Cancel activity', 'Registration will close. Booked students will see your reason.',
            {confirmText:published.details.title, maxLength:2000, confirmLabel:'Cancel activity'});
          if (!reason) return;
          await api(`/api/v1/activities/${activity.id}/cancel`, 'POST', {title:published.details.title, versionId:published.id, reason});
          await reloadAll(); notice('Activity cancelled.');
        }));
      }
      actions.append(button('Delete activity', async () => {
        const reason = await confirmActivityDeletion(published.details.title);
        if (!reason) return;
        await api(`/api/v1/activities/${activity.id}`, 'DELETE', {versionId:version.id, revision:version.revision, reason});
        await reloadAll(); notice('Activity deleted.');
      }));
    }
    if (version.status === 'DRAFT') {
      actions.append(button('Edit draft', async () => openDraft(await api(`/api/v1/activities/${activity.id}/workspace`))));
      actions.append(button('Delete draft', async () => {
        if (!await confirmAction('Delete this saved draft?')) return;
        await api(`/api/v1/activities/${activity.id}/draft`, 'DELETE', {versionId:version.id, revision:version.revision});
        await reloadAll(); notice('Draft deleted.');
      }));
      actions.append(button('Submit for review', async () => {
        if (!await confirmAction('Submit this saved version for review? Its content will be locked while it is reviewed.')) return;
        await api(`/api/v1/activities/${activity.id}/submit`, 'POST', { versionId:version.id, revision:version.revision });
        await reloadAll(); showView('clubs'); notice('Activity submitted. It is now waiting for a reviewer.');
      }, 'primary compact'));
    }
    if (!activity.cancelReason && (version.status === 'CHANGES_REQUESTED' || (version.status === 'INVALIDATED' && !published))) actions.append(button('Revise activity', async () => {
      const next = await api(`/api/v1/activities/${activity.id}/revisions`, 'POST');
      await reloadAll(); showView('clubs'); openDraft(next);
      notice('A new draft was created. The previous version and reviewer feedback are preserved.');
    }));
    actions.append(button('View history', async () => {
      const fresh = await api(`/api/v1/activities/${activity.id}/workspace`);
      const blocks = fresh.versions.map(version => versionHistoryBlock(version, fresh.clubName));
      openDetails('Version history', blocks);
    }));
    row.append(actions); $('organise-list').append(row);
  });
}
function versionHistoryBlock(version, clubName) {
  const block = node('section', '', 'version-history');
  block.append(node('h3', `${version.details.title} · Version ${version.versionNumber} · ${statusLabel(version.status)}`),
    detailBlock(version.details, clubName));
  if (version.submittedAt) block.append(node('p', `Submitted ${dateText(version.submittedAt)}`, 'small muted'));
  if (version.invalidReason) block.append(node('p', version.invalidReason, 'review-feedback'));
  if (version.review) {
    const {reviewerName, reviewedAt, comment} = version.review;
    block.append(node('p', `Reviewed by ${reviewerName} · ${dateText(reviewedAt)}`, 'small muted'));
    if (comment) block.append(node('p', comment, 'review-feedback'));
  }
  return block;
}

async function showReviewHistory() {
  const entries = await api('/api/v1/reviews/history');
  const blocks = entries.map(({version,clubName}) => versionHistoryBlock(version,clubName));
  openDetails('Review history', blocks.length ? blocks : [node('p', 'No reviews recorded for your clubs yet.')]);
}

async function showRoster(id, title) {
  const roster = await api(`/api/v1/activities/${id}/participants`);
  const list = node('ul', '', 'participant-list');
  roster.participants.forEach(person => list.append(node('li', `${person.name} · ${person.campusNumber}`)));
  const summary = node('p', `${roster.participants.length} registered · ${roster.capacity} places`);
  openDetails(`Participants · ${title}`, [summary, list, button('Refresh list', () => showRoster(id, title))]);
}

function renderNotices(notices) {
  const deliveries = new Map();
  for (const item of notices) {
    if (item.kind === 'ACTIVITY_REMINDER' && !deliveries.has(item.activityId)) deliveries.set(item.activityId, Date.parse(item.createdAt));
  }
  let delivered = false;
  myRegistrations = myRegistrations.map(item => {
    if (!item.remindAt || !(Date.parse(item.remindAt) <= deliveries.get(item.activity.id))) return item;
    delivered = true;
    return {...item, remindAt:null};
  });
  if (delivered && activeView === 'mine') renderMine();
  const sameNotices = shownNotices.length === notices.length && notices.every((item, index) =>
    shownNotices[index].id === item.id && shownNotices[index].acknowledgedAt === item.acknowledgedAt);
  if (sameNotices && $('notice-archive').childElementCount) return;
  shownNotices = notices;
  const unread = notices.filter(item => !item.acknowledgedAt);
  $('unread-panel').hidden = unread.length === 0;
  const card = (item, acknowledge) => {
    const row = node('article', '', 'update-row');
    const message = item.activityStartsAt ? `${item.message} Starts ${dateText(item.activityStartsAt)}.` : item.message;
    row.append(node('p', message), node('small', dateText(item.createdAt), 'muted'));
    if (acknowledge) row.append(button('I understand', async () => {
      await api(`/api/v1/notifications/${item.id}/acknowledge`, 'POST');
      await reloadAll();
    }));
    else if (item.acknowledgedAt) row.append(node('small', 'Acknowledged', 'muted'));
    return row;
  };
  $('unread-list').replaceChildren(...unread.map(item => card(item, true)));
  $('notice-archive').replaceChildren(...notices.map(item => card(item, false)));
  if (!notices.length) $('notice-archive').append(node('p', 'No notifications yet.'));
}

function compareVersions(current, previous, heading) {
  const section = node('section', '', 'version-history');
  section.append(node('h3', heading));
  const changeList = node('dl', '', 'field-differences');
  const labels = {title:'Title',description:'Description',location:'Venue',requirements:'Requirements',capacity:'Capacity',
    registrationOpensAt:'Registration opens',registrationClosesAt:'Registration closes',startsAt:'Starts',endsAt:'Ends'};
  for (const [key, label] of Object.entries(labels)) {
    const before = previous.details[key], after = current.details[key];
    if (before === after) continue;
    const display = value => times.includes(key) ? dateText(value) : String(value || 'None');
    changeList.append(node('dt', label), node('dd', `${display(before)} → ${display(after)}`));
  }
  section.append(changeList.children.length ? changeList : node('p', 'No fields changed.'));
  if (previous.review) section.append(node('p', `Previous decision: ${statusLabel(previous.status)} · ${previous.review.comment || 'No comment'}`));
  return section;
}

function renderReviews(items, listId = 'review-list') {
  if (listId === 'review-list') $('review-count').textContent = `${items.length} pending`;
  const list = $(listId);
  list.replaceChildren();
  if (!items.length) list.append(empty('You are all caught up', 'There are no pending submissions.'));
  const sortTime = item => Date.parse($('queue-sort').value === 'deadline' ? item.version.details.registrationClosesAt : item.version.submittedAt);
  [...items].sort((a,b) => sortTime(a) - sortTime(b) || a.version.id - b.version.id).forEach(item => {
    const {row, content} = activityRow(item.version.details, item.clubName, 'PENDING_REVIEW');
    content.append(node('p', `Version ${item.version.versionNumber} · Submitted ${dateText(item.version.submittedAt)} · Registration closes ${dateText(item.version.details.registrationClosesAt)}`, 'small muted'));
    row.append(button('Review activity', () => {
      const blocks = [detailBlock(item.version.details, item.clubName)];
      if (item.previous) blocks.push(compareVersions(item.version, item.previous, `Changes since version ${item.previous.versionNumber}`));
      if (item.published && item.published.id !== item.previous?.id)
        blocks.push(compareVersions(item.version, item.published, 'Changes from the published version'));
      openDetails(item.version.details.title, blocks);
      reviewing = item;
      $('review-form').reset(); $('review-comment').required = false; $('review-form').hidden = false;
    }, 'primary compact'));
    list.append(row);
  });
}
function detailBlock(details, clubName) {
  const block = node('div', '', 'activity-details');
  block.append(node('p', clubName, 'eyebrow activity-club'), node('p', details.description, 'preserve-lines'));
  const list = node('dl');
  const fields = [ ['Location', details.location], ['Maximum participants', String(details.capacity)],
    ['Registration opens', dateText(details.registrationOpensAt)], ['Registration closes', dateText(details.registrationClosesAt)],
    ['Activity start time', dateText(details.startsAt)], ['Activity end time', dateText(details.endsAt)],
    ['Participation requirements', details.requirements || 'None specified.'] ];
  fields.forEach(([label, value]) => list.append(node('dt', label), node('dd', value)));
  block.append(list); return block;
}
function openDetails(title, blocks) {
  reviewing = null;
  $('activity-detail-title').textContent = title;
  $('activity-detail-content').replaceChildren(...blocks);
  $('review-form').hidden = true; $('review-error').hidden = true;
  if (!$('activity-detail-dialog').open) $('activity-detail-dialog').showModal();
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
      if (!version.details[key]) return;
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
  $('discovery-filters').addEventListener('submit', event => event.preventDefault());
  $('search-activities').addEventListener('input', () => renderPublished(publishedActivities));
  $('queue-sort').addEventListener('change', renderClubWorkspace);
  $('review-history').addEventListener('click', event => busy(event.currentTarget, showReviewHistory));
  document.addEventListener('campus-signed-out', resetActivityViews);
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
  $('new-announcement').addEventListener('click', () => {
    $('announcement-form').reset(); $('announcement-error').hidden = true;
    $('announcement-club').textContent = selectedClub.name;
    $('announcement-dialog').showModal(); $('announcement-title').focus();
  });
  $('close-announcement').addEventListener('click', () => $('announcement-dialog').close());
  $('announcement-dialog').addEventListener('cancel', event => {
    if ($('submit-announcement').disabled) event.preventDefault();
  });
  $('announcement-form').addEventListener('submit', event => {
    event.preventDefault();
    const submit = $('submit-announcement');
    if (submit.disabled || !selectedClub) return;
    $('announcement-error').hidden = true;
    const request = Object.fromEntries(new FormData(event.currentTarget));
    const session = sessionRevision;
    const clubId = selectedClub.id;
    $('close-announcement').disabled = true;
    busy(submit, async () => {
      try {
        await api(`/api/v1/clubs/${clubId}/announcements`, 'POST', request);
        if (session !== sessionRevision) return;
        $('announcement-dialog').close(); notice('Announcement published.');
      } finally {
        $('close-announcement').disabled = false;
      }
    }, error => {
      if (session === sessionRevision) dialogError(error, 'announcement-error', 'announcement-dialog');
    });
  });
  $('close-reminder').addEventListener('click', () => $('reminder-dialog').close());
  $('reminder-dialog').addEventListener('cancel', event => {
    if ($('reminder-form').getAttribute('aria-busy') === 'true') event.preventDefault();
  });
  $('reminder-form').addEventListener('submit', event => {
    event.preventDefault();
    const value = $('reminder-time').value;
    const time = new Date(value);
    if (!Number.isFinite(time.getTime()) || localInput(time) !== value) {
      dialogError(new Error('Choose a valid reminder date and time.'), 'reminder-error', 'reminder-dialog');
      return;
    }
    changeReminder(time.toISOString());
  });
  $('remove-reminder').addEventListener('click', () => changeReminder(null));
  $('close-activity').addEventListener('click', () => $('activity-dialog').close());
  $('close-detail').addEventListener('click', () => $('activity-detail-dialog').close());
  $('review-form').addEventListener('change', event => {
    if (event.target.name === 'decision') $('review-comment').required = event.target.value !== 'APPROVE';
  });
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
    for (const id of ['activity-requirements','activity-description','activity-location']) $(id).required = submitForReview;
    for (const id of timeIds) {
      const fields = ['date','hour','minute'].map(part => $(`${id}-${part}`));
      const required = submitForReview || fields.some(field => field.value);
      fields.forEach(field => field.required = required);
    }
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
      times.forEach((key, index) => details[key] = $(`${timeIds[index]}-date`).value ? readTime(timeIds[index]) : '');
      const enteredTimes = times.map(key => details[key]).filter(Boolean).map(Date.parse);
      if (enteredTimes.some((value, index) => index > 0 && enteredTimes[index-1] >= value)) {
        throw new Error('Times must follow this order: registration opens → registration closes → activity starts → activity ends.');
      }
      // Keep the saved ID and revision, including when submission fails, so retry edits this draft.
      if (draft) {
        const version = draft.versions[0];
        draft = await api(`/api/v1/activities/${draft.id}/draft`, 'PUT', {versionId:version.id, revision:version.revision, details, allowIncomplete:!submitForReview});
      } else draft = await api('/api/v1/activities', 'POST', {clubId, details, allowIncomplete:!submitForReview});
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
