import { ConsentPermissions } from '../features/privacy-notice/permissions';
import { SAMPLES_FEATURE, SamplePermissions } from '../features/samples/permissions';
import { StaffPermissions } from '../features/staff/permissions';
import { VISITS_FEATURE, VisitPermissions } from '../features/visits/permissions';
import { adminSession, deskSession, lisEntitlements } from '../test/fixtures';
import { navigationFor } from './navigation';

const paths = (permissions: readonly string[], features: readonly string[] = [], readOnly: readonly string[] = []) =>
  navigationFor(new Set(permissions), {
    features: new Set(features),
    readOnlyFeatures: new Set(readOnly),
  }).map((group) => ({
    id: group.id,
    to: group.items.map((entry) => entry.to),
  }));

describe('the navigation', () => {
  it('groups the screens someone may open, and leaves out a group with none', () => {
    expect(paths([StaffPermissions.view, ConsentPermissions.viewNotice])).toEqual([
      { id: 'privacy', to: ['/privacy-notice'] },
      { id: 'setup', to: ['/staff'] },
    ]);
    expect(paths([])).toEqual([]);
  });

  it("leaves out a screen the lab's plan doesn't include", () => {
    expect(paths([SamplePermissions.receive])).toEqual([]);
    expect(paths([SamplePermissions.receive], [SAMPLES_FEATURE])).toEqual([{ id: 'samples', to: ['/samples'] }]);
  });

  it('keeps the screens that only show records once the plan leaves their feature out [REQ-SAAS-015]', () => {
    const permissions = [VisitPermissions.view, VisitPermissions.create, SamplePermissions.receive];
    expect(paths(permissions, [], [VISITS_FEATURE, SAMPLES_FEATURE])).toEqual([
      { id: 'frontDesk', to: ['/day-visits'] },
    ]);
  });

  it('offers a screen to whoever holds any of its permissions', () => {
    expect(paths([SamplePermissions.manageRacks], [SAMPLES_FEATURE])).toEqual([{ id: 'samples', to: ['/racks'] }]);
    expect(paths([SamplePermissions.store], [SAMPLES_FEATURE])).toEqual([
      { id: 'samples', to: ['/storage', '/racks'] },
    ]);
  });

  it('offers the breach register to whoever manages it, and only the report to everyone else', () => {
    expect(paths([ConsentPermissions.reportBreach])).toEqual([{ id: 'privacy', to: ['/breaches/new'] }]);
    expect(paths([ConsentPermissions.reportBreach, ConsentPermissions.manageBreaches])).toEqual([
      { id: 'privacy', to: ['/breaches'] },
    ]);
  });

  it('names each screen once', () => {
    const everything = [adminSession.permissions, deskSession.permissions].flat();
    const all = paths(everything, lisEntitlements.features).flatMap((group) => group.to);
    expect(new Set(all).size).toBe(all.length);
  });
});
