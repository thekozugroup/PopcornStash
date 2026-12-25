/**
 * The signed-in app shell: Astryx AppShell with a sticky 228px SideNav on
 * desktop (Home, every library the person can see with its own icon, Other
 * files, Inbox, Downloads, Settings); under 800px a compact top bar with a
 * menu drawer and a floating tab bar for the frequent destinations. Owns the libraries list for every page below it, route-change focus,
 * the skip link (AppShell's), and the window-wide file drop overlay.
 */
import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {AppShell} from '@astryxdesign/core/AppShell';
import {useAppShellMobile} from '@astryxdesign/core/AppShell';
import {Badge} from '@astryxdesign/core/Badge';
import {Button} from '@astryxdesign/core/Button';
import {IconButton} from '@astryxdesign/core/IconButton';
import {SideNav, SideNavItem, SideNavSection, useSideNavRenderMode} from '@astryxdesign/core/SideNav';
import {Text} from '@astryxdesign/core/Text';
import type {LucideIcon} from 'lucide-react';
import {useCallback, useLayoutEffect, useState} from 'react';
import {Link, Outlet, useLocation, useNavigate} from 'react-router';
import type {DownloadSession} from '../api/client';
import {useAuth} from '../auth/AuthProvider';
import {Brand} from '../components/Brand';
import {FileDropOverlay} from '../components/FileDropOverlay';
import {createFileHandoff, FileHandoffContext} from '../components/uploads/fileHandoff';
import {VpnStatusTag} from '../components/VpnStatusTag';
import {useFileDrop} from '../hooks/useFileDrop';
import {useInboxCount} from '../hooks/useInboxCount';
import {LibrariesProvider, useLibraries} from './LibrariesProvider';
import {NavPlaceContext, navPath, type NavPlace} from './navPlace';
import {useBrowsePosition} from './browsePosition';
import {NAV_ICON_SIZE, NAV_ICON_STROKE, SETTINGS, isActive, navGroups, quickDestinations} from './navigation';
import './AppLayout.css';

const MAIN_ID = 'astryx-app-shell-main';

const styles = stylex.create({
  sideNav: {
    width: 228,
  },
  brandRow: {
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
    flexGrow: 1,
    minWidth: 0,
    paddingInline: 6,
    paddingBlockStart: {default: 20, '@media (max-width: 799px)': 0},
    paddingBlockEnd: {default: 20, '@media (max-width: 799px)': 0},
  },
  footer: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'flex-start',
    gap: 12,
    paddingInline: 6,
    paddingBlockStart: 16,
    paddingBlockEnd: 12,
  },
  account: {
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
    width: '100%',
    minWidth: 0,
  },
  signOut: {
    minWidth: 48,
    minHeight: 48,
    paddingInline: 12,
    whiteSpace: 'normal',
  },
  accountName: {
    minWidth: 0,
  },
  main: {
    width: '100%',
    maxWidth: 1320,
    marginInline: 'auto',
    paddingBlockStart: {
      default: 28,
      '@media (max-width: 799px)': 20,
      '@media (min-width: 480px) and (max-width: 799px) and (max-height: 440px)': 8,
    },
    paddingBlockEnd: {
      default: 'clamp(40px, 6vw, 80px)',
      '@media (max-width: 799px)': 'calc(104px + env(safe-area-inset-bottom, 0px))',
    },
    paddingInline: {default: 'clamp(24px, 5vw, 64px)', '@media (max-width: 799px)': 20},
    minWidth: 0,
  },
  quickNav: {
    position: 'fixed',
    zIndex: 9,
    display: 'flex',
    gap: 2,
    width: 'max-content',
    maxWidth: 'calc(100% - 24px)',
    insetInline: 0,
    marginInline: 'auto',
    bottom: 'max(12px, env(safe-area-inset-bottom, 0px))',
    borderRadius: 'var(--radius-full)',
    padding: 4,
  },
  quickLink: {
    display: 'grid',
    placeItems: 'center',
    width: 'var(--kozu-touch-target)',
    height: 'var(--kozu-touch-target)',
    borderRadius: '50%',
    color: colorVars['--color-text-primary'],
    textDecoration: 'none',
    backgroundColor: {
      default: 'transparent',
      ':hover': colorVars['--color-overlay-hover'],
    },
    outlineStyle: {default: 'none', ':focus-visible': 'solid'},
    outlineWidth: 2,
    outlineColor: 'var(--kozu-focus, var(--color-accent))',
    outlineOffset: -2,
  },
  navIcon: {
    flexShrink: 0,
    display: 'block',
  },
});

function NavIcon({icon: Icon, size = NAV_ICON_SIZE}: {icon: LucideIcon; size?: number}) {
  return (
    <Icon
      size={size}
      strokeWidth={NAV_ICON_STROKE}
      aria-hidden="true"
      {...stylex.props(styles.navIcon)}
    />
  );
}

function QuickNav({place}: {place: NavPlace | null}) {
  const {isMobile} = useAppShellMobile();
  const pathname = navPath(useLocation().pathname, place);
  const {libraries} = useLibraries();
  if (!isMobile) return null;
  const destinations = quickDestinations(libraries ?? []);
  return (
    <nav aria-label="Quick links" data-kozu-dock {...stylex.props(styles.quickNav)}>
      {destinations.map(destination => {
        const active = isActive(destination, pathname);
        return (
          <Link
            key={destination.path}
            to={destination.path}
            aria-label={destination.label}
            title={destination.label}
            aria-current={active ? 'page' : undefined}
            {...stylex.props(styles.quickLink)}>
            <NavIcon icon={destination.icon} size={20} />
          </Link>
        );
      })}
    </nav>
  );
}

function PopcornSideNav({place}: {place: NavPlace | null}) {
  const pathname = navPath(useLocation().pathname, place);
  const {isMobile} = useAppShellMobile();
  const renderMode = useSideNavRenderMode();
  const inDrawer = renderMode === 'drawer' || renderMode === 'drawer-content';
  const {user, signOut} = useAuth();
  const inboxCount = useInboxCount();
  const {libraries} = useLibraries();

  return (
    <SideNav
      aria-label="Main navigation"
      className="popcorn-side-navigation"
      xstyle={isMobile ? undefined : styles.sideNav}
      header={
        <div data-brand-row {...stylex.props(styles.brandRow)}>
          <Brand />
          {!inDrawer && (
            <IconButton
              className="popcorn-settings-button"
              href={SETTINGS.path}
              label={SETTINGS.label}
              tooltip={SETTINGS.label}
              aria-current={isActive(SETTINGS, pathname) ? 'page' : undefined}
              variant="ghost"
              icon={<NavIcon icon={SETTINGS.icon} size={18} />}
            />
          )}
        </div>
      }
      footer={
        <div {...stylex.props(styles.footer)}>
          <VpnStatusTag />
          <div {...stylex.props(styles.account)}>
            <Text type="supporting" color="secondary" maxLines={1} xstyle={styles.accountName}>
              {user?.display_name ?? ''}
            </Text>
            <Button label="Sign out" variant="ghost" size="sm" xstyle={styles.signOut} onClick={() => void signOut()} />
          </div>
        </div>
      }>
      {navGroups(libraries ?? [], {includeSettings: inDrawer}).map(group => (
        <SideNavSection key={group.title} title={group.title} isHeaderHidden>
          {group.items.map(item => (
            <SideNavItem
              key={item.path}
              label={item.label}
              // A long library name ends in an ellipsis; the whole name stays in the
              // native tooltip (SideNavItem passes other attributes to its link).
              {...(item.libraryId ? {title: item.label} : {})}
              icon={<NavIcon icon={item.icon} />}
              href={item.path}
              isSelected={isActive(item, pathname)}
              endContent={
                item.path === '/inbox' && inboxCount ? (
                  <Badge variant="neutral" label={String(inboxCount)} />
                ) : undefined
              }
            />
          ))}
        </SideNavSection>
      ))}
    </SideNav>
  );
}

export function AppLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const {downloadSession} = useAuth();
  const [handoff] = useState(createFileHandoff);
  useLayoutEffect(() => () => handoff.discardUnless(), [handoff]);
  useLayoutEffect(() => {
    handoff.discardUnless(location.state);
  }, [handoff, location.key, location.state]);
  const {remember, restore} = useBrowsePosition(MAIN_ID);

  const onFiles = useCallback(
    (files: File[], session: DownloadSession) => {
      void handoff.send(session, files, token => navigate('/downloads', {state: token}));
    },
    [handoff, navigate],
  );
  const {isDragging} = useFileDrop({onFiles, downloadSession});
  // The place a page names for itself (an item's library), for the sidebar and quick links.
  const [place, setPlace] = useState<NavPlace | null>(null);

  return (
    <LibrariesProvider>
      <NavPlaceContext.Provider value={setPlace}>
        <AppShell height="auto" variant="wash" sideNav={<PopcornSideNav place={place} />}>
          <div onClickCapture={remember} {...stylex.props(styles.main)}>
            <QuickNav place={place} />
            <FileHandoffContext value={handoff}>
              <Outlet context={restore} />
            </FileHandoffContext>
          </div>
        </AppShell>
      </NavPlaceContext.Provider>
      <FileDropOverlay isVisible={isDragging} />
    </LibrariesProvider>
  );
}
