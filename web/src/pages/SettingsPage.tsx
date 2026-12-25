/**
 * Settings frame: the Settings heading, the section navigation (owner-only
 * sections hidden from members), and the selected section below. Each
 * section has its own address (`/settings/vpn`, `/settings/system`).
 *
 * The content column can be narrow even on tablets with a sidebar. Swap the
 * tabs for one picker whenever the available space or text size calls for it.
 */
import * as stylex from '@stylexjs/stylex';
import {Selector} from '@astryxdesign/core/Selector';
import {Tab, TabList} from '@astryxdesign/core/TabList';
import {Navigate, Outlet, useLocation, useNavigate} from 'react-router';
import {useAuth} from '../auth/AuthProvider';
import {PageHeader} from '../components/PageHeader';

export interface SettingsSection {
  path: string;
  label: string;
  ownerOnly: boolean;
}

export const SETTINGS_SECTIONS: SettingsSection[] = [
  {path: 'vpn', label: 'VPN', ownerOnly: true},
  {path: 'devices', label: 'Devices', ownerOnly: false},
  {path: 'people', label: 'People', ownerOnly: true},
  {path: 'security', label: 'Security', ownerOnly: false},
  {path: 'libraries', label: 'Libraries', ownerOnly: true},
  {path: 'transcoding', label: 'Transcoding', ownerOnly: true},
  {path: 'system', label: 'System', ownerOnly: true},
];

const styles = stylex.create({
  nav: {
    containerType: 'inline-size',
    marginBottom: {default: 32, '@media (max-width: 520px)': 24},
  },
  ownerTabs: {display: {default: 'block', '@container (width < 42rem)': 'none'}},
  ownerPicker: {display: {default: 'none', '@container (width < 42rem)': 'block'}},
  memberTabs: {display: {default: 'block', '@container (width < 13rem)': 'none'}},
  memberPicker: {display: {default: 'none', '@container (width < 13rem)': 'block'}},
});

export function useSettingsSections(): SettingsSection[] {
  const {isOwner} = useAuth();
  return SETTINGS_SECTIONS.filter(section => isOwner || !section.ownerOnly);
}

/** `/settings` opens the first section this person can use. */
export function SettingsIndex() {
  const sections = useSettingsSections();
  return <Navigate to={sections[0]?.path ?? 'security'} replace />;
}

export default function SettingsPage() {
  const sections = useSettingsSections();
  const navigate = useNavigate();
  const {pathname} = useLocation();
  const current = pathname.split('/')[2] ?? '';
  const ownerSections = sections.some(section => section.ownerOnly);

  const tabs = (
    <TabList value={current} onChange={() => undefined}>
      {sections.map(section => (
        <Tab key={section.path} value={section.path} label={section.label} href={`/settings/${section.path}`} />
      ))}
    </TabList>
  );

  // No subtitle: the navigation right below already lists what Settings
  // holds, and each section opens with one sentence of its own.
  return (
    <>
      <PageHeader title="Settings" />
      <div {...stylex.props(styles.nav)}>
        <div {...stylex.props(ownerSections ? styles.ownerTabs : styles.memberTabs)}>{tabs}</div>
        <nav aria-label="Settings sections" {...stylex.props(ownerSections ? styles.ownerPicker : styles.memberPicker)}>
          <Selector
            label="Section"
            isLabelHidden
            options={sections.map(section => ({value: section.path, label: section.label}))}
            value={current}
            onChange={value => {
              if (value !== current) navigate(`/settings/${value}`);
            }}
            width="100%"
            presentation="adaptive"
          />
        </nav>
      </div>
      <Outlet />
    </>
  );
}
