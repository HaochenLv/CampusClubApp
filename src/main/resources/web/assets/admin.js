import { $, api, node, notice, showSession, report, busy, button, announcementCard, empty, fillUsers, confirmAction, confirmReason, confirmActivityDeletion, clearLoginError, showLoginError, configureLoginControls, configureAutoRefresh, sameData } from './common.js';
const auditDateTimeFormat = new Intl.DateTimeFormat(document.documentElement.lang, {dateStyle:'medium', timeStyle:'medium'});
const base = '/admin/api';
let users = [], clubs = [], activities = [];
let clubDetailRevision = 0;
let announcementRevision = 0;
let activityRevision = 0;
const userName = id => { const user = users.find(item => item.id === id); return user ? `${user.fullName} · ${user.campusNumber}` : `User ${id}`; };
const eligible = () => users.filter(user => user.status === 'ACTIVE');
const requestedClub = () => new URLSearchParams(window.location.search).get('club');

function renderActivities(list, items, showClub) {
  list.replaceChildren(...items.map(item => {
    const row = node('article', '', 'club-row');
    const title = item.title || 'Untitled draft';
    const remove = button('Delete activity', async () => {
      const reason = await confirmActivityDeletion(title);
      if (!reason) return;
      await api(`${base}/activities/${item.id}`, 'DELETE', {versionId:item.versionId, revision:item.revision, reason});
      await loadDashboard();
      notice('Activity deleted.');
    });
    const content = node('div', '', 'content');
    const status = item.status.toLowerCase().replaceAll('_', ' ');
    content.append(node('h3', title), node('p', showClub ? `${item.club} · ${status}` : status, 'muted'));
    row.append(content, remove);
    return row;
  }));
  if (!items.length) list.append(node('p', 'No activities yet.', 'muted'));
}

async function loadDashboard(focus = false) {
  activityRevision++;
  [users, clubs, activities] = await Promise.all([api(`${base}/accounts`), api(`${base}/clubs`), api(`${base}/activities`)]);
  const clubFilter = $('club-filter'), selected = clubFilter.value;
  clubFilter.replaceChildren(new Option('All clubs', ''), ...clubs.map(club => new Option(club.name, String(club.id))));
  clubFilter.value = selected;
  renderAccounts();
  renderActivities($('admin-activities'), activities, true);
  $('club-count').textContent = `${clubs.length} ${clubs.length === 1 ? 'club' : 'clubs'}`;
  $('club-list').replaceChildren();
  if (!clubs.length) $('club-list').append(empty('Start with your first club', 'Create a club and choose its organiser and reviewer.'));
  clubs.forEach(club => {
    const row = node('article', '', 'club-row');
    const content = node('div', '', 'content');
    content.append(node('h3', club.name), node('p', club.description || 'No description added.', 'muted'), node('span', club.status, 'badge'));
    const manage = button('Manage', async () => {
      openClubLocation(club.id);
      await loadDashboard(true);
    });
    manage.id = `manage-club-${club.id}`;
    manage.setAttribute('aria-controls', 'club-detail');
    row.append(content, manage);
    $('club-list').append(row);
  });
  await loadDetail(focus);
  await loadAdminAnnouncements();
}

async function refreshActivityLists(canApply) {
  const revision = activityRevision;
  const latest = await api(`${base}/activities`);
  if (revision !== activityRevision || !canApply() || sameData(activities, latest)) return;
  const clubList = $('club-activities');
  if (clubList) {
    const clubId = Number(clubList.dataset.clubId);
    const previous = activities.filter(item => item.clubId === clubId);
    const next = latest.filter(item => item.clubId === clubId);
    if (!sameData(previous, next)) renderActivities(clubList, next, false);
  }
  activities = latest;
  renderActivities($('admin-activities'), activities, true);
}
async function loadAdminAnnouncements() {
  if (!$('admin-announcements').open) return;
  const revision = ++announcementRevision;
  const entries = await api(`${base}/announcements`);
  if (revision !== announcementRevision || !$('admin-announcements').open) return;
  const list = $('admin-announcement-list');
  list.replaceChildren(...entries.map(entry => announcementCard(entry,
    auditDateTimeFormat.format(new Date(entry.publishedAt)), async () => {
      await api(`${base}/announcements/${entry.id}`, 'DELETE');
      await loadAdminAnnouncements();
      if (document.body.classList.contains('signed-in')) notice('Announcement deleted.');
    })));
  if (!entries.length) list.append(node('p', 'No announcements yet.', 'muted'));
}
function clearClubDetail() {
  clubDetailRevision++;
  const detail = $('club-detail');
  detail.hidden = true;
  detail.replaceChildren();
  $('club-overview').hidden = false;
}

function openClubLocation(clubId) {
  const url = new URL(window.location.href);
  const previousClub = url.searchParams.get('club');
  url.searchParams.set('club', String(clubId));
  if (previousClub === null) history.pushState({fromClubList:true}, '', url);
  else history.replaceState(history.state, '', url);
}

function clearClubLocation() {
  const url = new URL(window.location.href);
  url.searchParams.delete('club');
  history.replaceState(null, '', url);
}

async function loadDetail(focus = false) {
  const clubId = requestedClub();
  const club = clubs.find(item => String(item.id) === clubId);
  if (!club) {
    if (clubId !== null) clearClubLocation();
    clearClubDetail();
    if (focus) $('club-overview-title').focus();
    return;
  }
  const revision = ++clubDetailRevision;
  const roles = await api(`${base}/clubs/${club.id}/roles`);
  if (revision !== clubDetailRevision) return;
  const detail = $('club-detail');
  const heading = node('div', '', 'page-heading');
  const introduction = node('div');
  const title = node('h1', club.name); title.id = 'club-detail-title'; title.tabIndex = -1;
  introduction.append(title, node('p', club.description || 'No description added.', 'muted'));
  heading.append(introduction, button('Back to clubs', async () => {
    if (history.state?.fromClubList) { history.back(); return; }
    clearClubLocation();
    await loadDetail(true);
  }));
  detail.replaceChildren(heading);
  const statusActions = node('div', '', 'actions');
  statusActions.append(node('span', club.status, 'badge'), button(club.status === 'ACTIVE' ? 'Deactivate club' : 'Reactivate club', async () => {
    const next = club.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE';
    if (next === 'INACTIVE' && !await confirmAction(`Deactivate ${club.name}? Upcoming published activities will be cancelled, booked students notified, and pending reviews closed. Reactivation will not restore these activities.`)) return;
    await api(`${base}/clubs/${club.id}/status`, 'PATCH', { status: next });
    await loadDashboard(); notice(next === 'ACTIVE' ? 'Club reactivated.' : 'Club deactivated.');
  }));
  const access = node('section', '', 'panel');
  access.append(node('h2', 'Assigned people'));
  if (!roles.length) access.append(node('p', 'No roles assigned.', 'muted'));
  roles.forEach(assignment => {
    const row = node('div', '', 'role-row');
    const person = node('div', userName(assignment.userId));
    person.append(node('small', assignment.role.toLowerCase()));
    row.append(person, button('Remove', async () => {
      const reason = await confirmReason('Remove club role', `Remove ${assignment.role.toLowerCase()} access for ${userName(assignment.userId)} in ${club.name}?`);
      if (!reason) return;
      await api(`${base}/clubs/${club.id}/roles/${assignment.userId}/${assignment.role}`, 'DELETE', {reason});
      await loadDashboard(); notice('Role removed. The change takes effect immediately.');
    }));
    access.append(row);
  });
  if (club.status === 'ACTIVE') access.append(roleAssignmentForm(club, roles));
  else access.append(node('p', 'Reactivate this club to assign new people.', 'muted'));
  const activitySection = node('section', '', 'management');
  const activityList = node('div', '', 'club-list'); activityList.id = 'club-activities';
  activityList.dataset.clubId = String(club.id);
  const activityTitle = node('h2', 'Club activities'); activityTitle.id = 'club-activities-title';
  activitySection.setAttribute('aria-labelledby', activityTitle.id);
  activitySection.append(activityTitle, activityList);
  renderActivities(activityList, activities.filter(item => item.clubId === club.id), false);
  detail.append(statusActions, access, activitySection);
  $('club-overview').hidden = true;
  detail.hidden = false;
  if (focus) title.focus();
}

function roleAssignmentForm(club, roles) {
  const form = node('form');
  const roleLabel = node('label', 'Role'); roleLabel.htmlFor = 'assign-role';
  const role = node('select'); role.id = 'assign-role'; role.name = 'role';
  role.add(new Option('Organiser', 'ORGANISER')); role.add(new Option('Reviewer', 'REVIEWER'));
  const personLabel = node('label', 'Person'); personLabel.htmlFor = 'assign-person';
  const person = node('select'); person.id = 'assign-person'; person.name = 'userId'; person.required = true;
  const fill = () => fillUsers(person, eligible().filter(user => !roles.some(item => item.userId === user.id && item.role === role.value)));
  role.addEventListener('change', fill); fill();
  const submit = node('button', 'Assign role', 'primary'); submit.type = 'submit';
  form.append(roleLabel, role, personLabel, person, submit);
  form.addEventListener('submit', event => { event.preventDefault(); busy(submit, async () => {
    const userId = Number(person.value), chosenRole = role.value;
    const reason = await confirmReason('Assign club role', `Grant ${chosenRole.toLowerCase()} access for ${userName(userId)} in ${club.name}?`);
    if (!reason) return;
    await api(`${base}/clubs/${club.id}/roles`, 'POST', { userId, role:chosenRole, reason });
    await loadDashboard(); notice('Role assigned. The person can use it immediately.');
  }); });
  return form;
}
function renderAccounts() {
  const query = $('account-query').value.trim().toLocaleLowerCase();
  const role = $('role-filter').value, club = $('club-filter').value, status = $('status-filter').value;
  const exact = users.some(user => user.campusNumber.toLowerCase() === query);
  const matches = users.filter(user => {
    if (query && (exact ? user.campusNumber.toLowerCase() !== query : !user.fullName.toLocaleLowerCase().includes(query))) return false;
    if (status && user.status !== status) return false;
    return (!role && !club) || user.roles.some(item => (!role || item.role === role) && (!club || String(item.clubId) === club));
  });
  const list = $('account-list'); list.replaceChildren();
  if (!matches.length) list.append(empty('No matching accounts', 'Change or clear the filters.'));
  for (const user of matches) {
    const row = node('article', '', 'club-row'), info = node('div', '', 'content');
    info.append(node('h3', user.fullName), node('p', `${user.campusNumber} · ${user.accountType.toLowerCase()} · ${user.status.toLowerCase()}`));
    const roles = user.roles.map(item => `${item.clubName} (${item.role.toLowerCase()})`);
    info.append(node('p', roles.join(' · ') || 'No club roles', 'muted'));
    const active = user.status === 'ACTIVE', action = active ? 'Suspend access' : 'Restore access';
    row.append(info, button(action, async () => {
      const effect = active ? 'This signs the user out on all devices and prevents new sign-ins.' : 'The user can sign in again with their existing club roles.';
      const reason = await confirmReason(action, `${user.fullName} · ${user.campusNumber}. ${effect}`, {confirmLabel:action});
      if (!reason) return;
      await api(`${base}/users/${user.id}/status`, 'PATCH', {status:active ? 'SUSPENDED' : 'ACTIVE',
        expectedStatus:user.status, campusNumber:user.campusNumber, reason});
      await loadDashboard(); notice(active ? 'Account suspended.' : 'Access restored.');
    }));
    list.append(row);
  }
}
$('directory-filters').addEventListener('submit', event => event.preventDefault());
$('directory-filters').addEventListener('input', renderAccounts);
$('directory-filters').addEventListener('reset', () => queueMicrotask(renderAccounts));
$('admin-announcements').addEventListener('toggle', () => loadAdminAnnouncements().catch(report));
document.addEventListener('campus-signed-out', () => {
  activityRevision++;
  $('directory-filters').reset(); $('directory').open = false; users = []; clubs = []; activities = [];
  $('admin-announcements').open = false; announcementRevision++;
  ['account-list','admin-activities','admin-announcement-list','audit-list','club-list'].forEach(id => $(id).replaceChildren());
  clearClubDetail();
});
window.addEventListener('popstate', () => {
  if (!$('dashboard').hidden) loadDetail(true).catch(report);
});
async function openDashboard() { showSession(true); await loadDashboard(); notice(); }
async function restore() {
  $('retry').hidden = true;
  try { await api(`${base}/auth/me`); await openDashboard(); }
  catch (error) {
    if (error.status === 401) { showSession(false); notice(); }
    else { notice(error.message); $('retry').hidden = false; }
  }
}
$('login-form').addEventListener('submit', event => {
  event.preventDefault();
  clearLoginError();
  const data = Object.fromEntries(new FormData(event.currentTarget));
  busy(event.submitter, async () => { await api(`${base}/auth/login`, 'POST', data); $('password').value = ''; await openDashboard().catch(report); }, showLoginError);
});
$('logout').addEventListener('click', event => busy(event.currentTarget, async () => {
  await api(`${base}/auth/logout`, 'POST');
  showSession(false); notice('You have signed out.'); $('username').focus();
}));
$('refresh').addEventListener('click', event => busy(event.currentTarget, async () => { await loadDashboard(); notice('Up to date.'); }));
$('retry').addEventListener('click', restore);
$('new-club').addEventListener('click', () => {
  $('create-form').reset(); $('create-error').hidden = true;
  fillUsers($('organiser'), eligible()); fillUsers($('reviewer'), eligible());
  $('create-dialog').showModal(); $('club-name').focus();
});
$('close-dialog').addEventListener('click', () => $('create-dialog').close());
$('create-form').addEventListener('submit', event => {
  event.preventDefault();
  const data = Object.fromEntries(new FormData(event.currentTarget));
  data.organiserId = Number(data.organiserId); data.reviewerId = Number(data.reviewerId);
  busy(event.submitter, async () => {
    const club = await api(`${base}/clubs`, 'POST', data);
    openClubLocation(club.id); $('create-dialog').close(); await loadDashboard(true); notice('Club created. Initial roles are assigned.');
  }, error => {
    if (error.status === 401) { $('create-dialog').close(); report(error); }
    else { $('create-error').textContent = error.message; $('create-error').hidden = false; }
  });
});
$('load-audit').addEventListener('click', event => busy(event.currentTarget, async () => {
  const entries = await api(`${base}/audit-logs`);
  $('audit-list').replaceChildren();
  entries.forEach(entry => $('audit-list').append(node('p', `${auditDateTimeFormat.format(new Date(entry.occurredAt))} · Admin ${entry.adminId} · ${entry.action.toLowerCase().replaceAll('_', ' ')} · ${entry.target}${entry.details ? ` · ${entry.details}` : ''}`, 'audit-entry')));
}));
configureLoginControls();
configureAutoRefresh(refreshActivityLists);
restore();
