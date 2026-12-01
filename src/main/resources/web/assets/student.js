import { $, api, node, notice, showSession, report, busy, button, empty, clearLoginError, showLoginError, closeAccountMenu, configureLoginControls, configureAutoRefresh, sameData } from './common.js';
import { configureActivities, loadActivityViews, openClubManagement } from './activities.js';

const roleName = role => role === 'ORGANISER' ? 'Organiser' : 'Reviewer';
let displayedProfile = null;
function renderClubs(roles) {
  const clubs = [...new Map(roles.map(role => [role.clubId, {id:role.clubId, name:role.clubName}])).values()];
  $('club-count').textContent = `${clubs.length} ${clubs.length === 1 ? 'club' : 'clubs'}`;
  $('club-list').replaceChildren();
  if (!clubs.length) $('club-list').append(empty('You have no clubs yet', 'You do not currently manage or review any clubs. A club will appear here when an administrator assigns you a role.'));
  for (const club of clubs) {
    const row = node('article', '', 'club-row');
    const content = node('div', '', 'content');
    content.append(node('h3', club.name));
    roles.filter(role => role.clubId === club.id).forEach(role => content.append(node('span', roleName(role.role), 'badge')));
    row.append(content, button('Open club', () => openClubManagement(club.id)));
    $('club-list').append(row);
  }
}
function renderProfile(user, roles) {
  $('profile-details').replaceChildren();
  for (const [label, value] of [['Name',user.fullName], ['Campus number',user.campusNumber], ['Identity',user.accountType === 'STUDENT' ? 'Student' : 'Teacher'], ['Account status',user.status]]) {
    $('profile-details').append(node('dt', label), node('dd', value));
  }
  $('profile-roles').replaceChildren();
  if (!roles.length) $('profile-roles').append(node('p', 'No club management roles assigned.', 'muted'));
  roles.forEach(role => {
    const row = node('p', role.clubName, 'profile-role');
    row.append(node('span', roleName(role.role), 'badge'));
    $('profile-roles').append(row);
  });
}
function renderIdentity(user) {
  $('identity').textContent = user.fullName;
  $('account-name').textContent = user.fullName;
  $('account-meta').textContent = `${user.accountType === 'STUDENT' ? 'Student' : 'Teacher'} · ${user.campusNumber}`;
  $('account-avatar').textContent = user.fullName.trim().split(/\s+/).map(part => part[0]).slice(0,2).join('').toUpperCase();
}
async function openDashboard(user) {
  renderIdentity(user);
  showSession(true);
  await loadDashboard(user);
  notice();
}
async function loadDashboard(user, canApply = null) {
  const roles = await api('/api/v1/users/me/roles');
  if (canApply && !canApply()) return;
  const profile = {user, roles};
  if (canApply && !sameData(displayedProfile?.user, user)) renderIdentity(user);
  if (!canApply || !sameData(displayedProfile, profile)) {
    renderClubs(roles); renderProfile(user, roles);
    displayedProfile = profile;
  }
  await loadActivityViews(roles, user, canApply);
}
async function restore() {
  $('retry').hidden = true;
  try { await openDashboard(await api('/api/v1/users/me')); }
  catch (error) {
    if (error.status === 401) { showSession(false); notice(); }
    else { notice(error.message); $('retry').hidden = false; }
  }
}
$('login-form').addEventListener('submit', event => {
  event.preventDefault(); clearLoginError();
  const data = Object.fromEntries(new FormData(event.currentTarget));
  data.campusNumber = data.campusNumber.trim().toLowerCase();
  busy(event.submitter, async () => {
    const user = await api('/api/v1/auth/login', 'POST', data);
    $('password').value = '';
    await openDashboard(user).catch(report);
  }, showLoginError);
});
$('logout').addEventListener('click', event => busy(event.currentTarget, async () => {
  await api('/api/v1/auth/logout', 'POST');
  $('identity').textContent = '';
  ['club-list', 'profile-details', 'profile-roles'].forEach(id => $(id).replaceChildren());
  showSession(false); notice('You have signed out.'); $('campus-number').focus();
}));
$('refresh').addEventListener('click', event => busy(event.currentTarget, async () => {
  await openDashboard(await api('/api/v1/users/me')); notice('Up to date.');
}));
$('retry').addEventListener('click', restore);
configureLoginControls();
$('account-trigger').addEventListener('click', () => {
  const open = $('account-panel').hidden;
  $('account-panel').hidden = !open;
  $('account-trigger').setAttribute('aria-expanded', String(open));
});
document.addEventListener('click', event => {
  if (!$('account-navigation').contains(event.target)) closeAccountMenu();
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape' && !$('account-panel').hidden) { event.preventDefault(); closeAccountMenu(true); }
});
$('account-navigation').addEventListener('focusout', event => {
  if (event.relatedTarget && !$('account-navigation').contains(event.relatedTarget)) closeAccountMenu();
});
$('account-panel').addEventListener('click', event => {
  if (event.target.closest('button')) closeAccountMenu();
});
configureActivities(async () => openDashboard(await api('/api/v1/users/me')));
configureAutoRefresh(async canApply => {
  const user = await api('/api/v1/users/me');
  if (canApply()) await loadDashboard(user, canApply);
});
restore();

if (window.isSecureContext && 'serviceWorker' in navigator) {
  navigator.serviceWorker.register('/sw.js').catch(() => { /* The online app also works without installation. */ });
}
