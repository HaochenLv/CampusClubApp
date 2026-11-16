import { $, api, node, notice, showSession, report, busy, button, empty, fillUsers, confirmAction, confirmReason, clearLoginError, showLoginError, configureLoginControls } from './common.js';
const base = '/admin/api';
let users = [], clubs = [], selectedId = null;
const userName = id => { const user = users.find(item => item.id === id); return user ? `${user.fullName} · ${user.campusNumber}` : `User ${id}`; };
const eligible = () => users.filter(user => user.status === 'ACTIVE');
async function loadDashboard() {
  const [accounts, clubList, activities] = await Promise.all([api(`${base}/accounts`), api(`${base}/clubs`), api(`${base}/activities`)]);
  users = accounts; clubs = clubList;
  const clubFilter = $('club-filter'), selected = clubFilter.value;
  clubFilter.replaceChildren(new Option('All clubs', ''), ...clubs.map(club => new Option(club.name, String(club.id))));
  clubFilter.value = selected;
  renderAccounts();
  $('admin-activities').replaceChildren(...activities.map(item => node('p', `${item.title} · ${item.club} · ${item.status.toLowerCase().replaceAll('_', ' ')}`, 'audit-entry')));
  if (!activities.length) $('admin-activities').append(node('p', 'No activities yet.'));
  $('club-count').textContent = `${clubs.length} ${clubs.length === 1 ? 'club' : 'clubs'}`;
  $('club-list').replaceChildren();
  if (!clubs.length) $('club-list').append(empty('Start with your first club', 'Create a club and choose its organiser and reviewer.'));
  clubs.forEach(club => {
    const row = node('article', '', 'club-row');
    const content = node('div', '', 'content');
    content.append(node('h3', club.name), node('p', club.description || 'No description added.', 'muted'), node('span', club.status, 'badge'));
    row.append(content, button('Manage', async () => { selectedId = club.id; await loadDetail(); $('club-detail').focus(); notice(); }));
    $('club-list').append(row);
  });
  if (selectedId !== null) await loadDetail();
}
async function loadDetail() {
  const club = clubs.find(item => item.id === selectedId);
  if (!club) return;
  const roles = await api(`${base}/clubs/${club.id}/roles`);
  const detail = $('club-detail');
  detail.replaceChildren(node('p', 'CLUB ACCESS', 'eyebrow'), node('h2', club.name), node('p', club.description || 'No description added.', 'muted'));
  const statusActions = node('div', '', 'actions');
  statusActions.append(node('span', club.status, 'badge'), button(club.status === 'ACTIVE' ? 'Deactivate club' : 'Reactivate club', async () => {
    const next = club.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE';
    if (next === 'INACTIVE' && !await confirmAction(`Deactivate ${club.name}? Upcoming published activities will be cancelled, booked students notified, and pending reviews closed. Reactivation will not restore these activities.`)) return;
    await api(`${base}/clubs/${club.id}/status`, 'PATCH', { status: next });
    await loadDashboard(); notice(next === 'ACTIVE' ? 'Club reactivated.' : 'Club deactivated.');
  }));
  detail.append(statusActions, node('h3', 'Assigned people'));
  if (!roles.length) detail.append(node('p', 'No roles assigned.', 'muted'));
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
    detail.append(row);
  });
  if (club.status !== 'ACTIVE') { detail.append(node('p', 'Reactivate this club to assign new people.', 'muted')); return; }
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
  detail.append(form);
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
document.addEventListener('campus-signed-out', () => {
  $('directory-filters').reset(); $('directory').open = false; users = []; clubs = []; selectedId = null;
  ['account-list','admin-activities','audit-list','club-list','club-detail'].forEach(id => $(id).replaceChildren());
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
  selectedId = null; users = []; clubs = []; $('club-list').replaceChildren(); $('audit-list').replaceChildren();
  $('club-detail').replaceChildren(node('p', 'Select a club to manage access.', 'muted'));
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
    selectedId = club.id; $('create-dialog').close(); await loadDashboard(); notice('Club created. Initial roles are assigned.');
  }, error => {
    if (error.status === 401) { $('create-dialog').close(); report(error); }
    else { $('create-error').textContent = error.message; $('create-error').hidden = false; }
  });
});
$('load-audit').addEventListener('click', event => busy(event.currentTarget, async () => {
  const entries = await api(`${base}/audit-logs`);
  $('audit-list').replaceChildren();
  entries.forEach(entry => $('audit-list').append(node('p', `${new Date(entry.occurredAt).toLocaleString()} · Admin ${entry.adminId} · ${entry.action.toLowerCase().replaceAll('_', ' ')} · ${entry.target}${entry.details ? ` · ${entry.details}` : ''}`, 'audit-entry')));
}));
configureLoginControls();
restore();
