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
import {SideNav, SideNavItem, SideNavSection} from '@astryxdesign/core/SideNav';
import {Text} from '@astryxdesign/core/Text';
import type {LucideIcon} from 'lucide-react';
import {useCallback, useEffect, useRef, useState} from 'react';
import {Link, Outlet, useLocation, useNavigate} from 'react-router';
import {useAuth} from '../auth/AuthProvider';
import {Brand} from '../components/Brand';
import {FileDropOverlay} from '../components/FileDropOverlay';
import {VpnStatusTag} from '../components/VpnStatusTag';
import {useFileDrop} from '../hooks/useFileDrop';
import {useInboxCount} from '../hooks/useInboxCount';
import {LibrariesProvider, useLibraries} from './LibrariesProvider';
import {NavPlaceContext, navPath, type NavPlace} from './navPlace';
import {NAV_ICON_SIZE, NAV_ICON_STROKE, isActive, navGroups, quickDestinations} from './navigation';
import './AppLayout.css';

const MAIN_ID = 'astryx-app-shell-main';

const styles = stylex.create({
  sideNav: {
    width: 228,
  },
  brandRow: {
    display: 'flex',
    alignItems: 'center',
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
    borderTopWidth: 1,
    borderTopStyle: 'solid',
    borderTopColor: colorVars['--color-border'],
  },
  account: {
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 8,
    width: '100%',
    minWidth: 0,
  },
  accountName: {
    minWidth: 0,
  },
  main: {
    width: '100%',
    maxWidth: 1320,
    marginInline: 'auto',
    paddingBlockStart: {default: 28, '@media (max-width: 799px)': 20},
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
    display: 'grid',
    columnGap: 4,
    width: 'min(560px, calc(100% - 24px))',
    insetInline: 0,
    marginInline: 'auto',
    bottom: 'max(12px, env(safe-area-inset-bottom, 0px))',
    borderWidth: 1,
    borderStyle: 'solid',
    borderColor: colorVars['--color-border-emphasized'],
    borderRadius: 'var(--radius-container)',
    padding: 4,
  },
  quickLink: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 2,
    minWidth: 0,
    minHeight: 52,
    // No side padding: "Downloads" needs the whole cell on a 390px phone.
    paddingInline: 0,
    paddingBlock: 4,
    borderRadius: 'var(--radius-element)',
    color: colorVars['--color-text-primary'],
    fontSize: 12,
    fontWeight: 500,
    lineHeight: '16px',
    textDecoration: 'none',
    textAlign: 'center',
    backgroundColor: {
      default: 'transparent',
      ':hover': colorVars['--color-neutral'],
    },
    outlineStyle: {default: 'none', ':focus-visible': 'solid'},
    outlineWidth: 2,
    outlineColor: 'var(--kozu-focus, var(--color-accent))',
    outlineOffset: -2,
  },
  quickLinkActive: {
    color: colorVars['--color-text-primary'],
    backgroundColor: colorVars['--color-accent-muted'],
  },
  marker: {
    width: 4, height: 4, borderRadius: '50%', backgroundColor: 'transparent',
  },
  markerActive: {backgroundColor: colorVars['--color-text-accent']},
  quickLabel: {
    maxWidth: '100%',
    overflow: 'hidden',
    textOverflow: 'ellipsis',
    whiteSpace: 'nowrap',
  },
  navIcon: {
    flexShrink: 0,
  },
});

const columnStyles = stylex.create({
  // Give the fixed Downloads label its full width, including on 320px phones.
  columns: (count: number) => ({
    gridTemplateColumns: `repeat(${count - 1}, minmax(0, 1fr)) minmax(max-content, 1fr)`,
  }),
});

/** A destination's line icon; it takes the colour of the label beside it. */
function NavIcon({icon: Icon}: {icon: LucideIcon}) {
  return (
    <Icon
      size={NAV_ICON_SIZE}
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
    <nav aria-label="Quick links" data-kozu-dock {...stylex.props(styles.quickNav, columnStyles.columns(destinations.length))}>
      {destinations.map(destination => {
        const active = isActive(destination, pathname);
        return (
          <Link
            key={destination.path}
            to={destination.path}
            title={destination.libraryId ? destination.label : undefined}
            aria-current={active ? 'page' : undefined}
            {...stylex.props(styles.quickLink, active && styles.quickLinkActive)}>
            <NavIcon icon={destination.icon} />
            <span {...stylex.props(styles.quickLabel)}>{destination.label}</span>
            <span aria-hidden="true" {...stylex.props(styles.marker, active && styles.markerActive)} />
          </Link>
        );
      })}
    </nav>
  );
}

function PopcornSideNav({place}: {place: NavPlace | null}) {
  const pathname = navPath(useLocation().pathname, place);
  const {isMobile} = useAppShellMobile();
  const {user, signOut} = useAuth();
  const inboxCount = useInboxCount();
  const {libraries} = useLibraries();

  return (
    <SideNav
      aria-label="Main navigation"
      className="popcorn-side-navigation"
      xstyle={isMobile ? undefined : styles.sideNav}
      header={
        <div {...stylex.props(styles.brandRow)}>
          <Brand />
        </div>
      }
      footer={
        <div {...stylex.props(styles.footer)}>
          <VpnStatusTag />
          <div {...stylex.props(styles.account)}>
            <Text type="supporting" color="secondary" maxLines={1} xstyle={styles.accountName}>
              {user?.display_name ?? ''}
            </Text>
            <Button label="Sign out" variant="ghost" size="sm" onClick={() => void signOut()} />
          </div>
        </div>
      }>
      {navGroups(libraries ?? []).map(group => (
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
  const location = useLocation();
  const navigate = useNavigate();
  const lastPath = useRef(location.pathname);

  // Move focus to the main region on every in-app navigation so keyboard and
  // screen reader users start at the new page, not in the sidebar.
  useEffect(() => {
    if (lastPath.current === location.pathname) return;
    lastPath.current = location.pathname;
    window.scrollTo({top: 0});
    document.getElementById(MAIN_ID)?.focus({preventScroll: true});
  }, [location.pathname]);

  const onFiles = useCallback(
    (files: File[]) => navigate('/downloads', {state: {droppedFiles: files}}),
    [navigate],
  );
  const {isDragging} = useFileDrop({onFiles});
  // The place a page names for itself (an item's library), for the sidebar and quick links.
  const [place, setPlace] = useState<NavPlace | null>(null);

  return (
    <LibrariesProvider>
      <NavPlaceContext.Provider value={setPlace}>
        <AppShell height="auto" variant="section" sideNav={<PopcornSideNav place={place} />}>
          <div {...stylex.props(styles.main)}>
            <QuickNav place={place} />
            <Outlet />
          </div>
        </AppShell>
      </NavPlaceContext.Provider>
      <FileDropOverlay isVisible={isDragging} />
    </LibrariesProvider>
  );
}
