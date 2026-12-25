import {useEffect, useLayoutEffect, useRef, type MouseEvent, type RefObject} from 'react';
import {useLocation, useNavigationType, useOutletContext} from 'react-router';

interface Position {
  item: string;
  index: number;
  occurrenceFromEnd: number;
  top: number;
  left: number;
  scrollY: number;
}

type Restore = (loadMore?: () => void) => void;

function itemLinks(root: HTMLElement) {
  return Array.from(root.querySelectorAll<HTMLAnchorElement>('a[href^="/item/"]'));
}

// A title can appear in several shelves. Follow the activated link through
// reordering, and use the old page offset if the item has disappeared.
export function restorePosition(root: HTMLElement, position: Position, finish: () => void): Restore {
  let previousCount = 0;
  return loadMore => {
    const links = itemLinks(root);
    const matches = links.filter(link => link.pathname === position.item);
    // Starting playback can add another copy to Continue watching at the top.
    const link = matches.at(-position.occurrenceFromEnd);
    // Only retrace pages up to the original tile. Stop on a stalled cursor.
    if (loadMore && links.length <= position.index && links.length > previousCount) {
      previousCount = links.length;
      loadMore();
      return;
    }
    finish();
    const target = link ?? matches[0];
    if (!target) {
      window.scrollTo({top: position.scrollY, behavior: 'instant'});
      return;
    }
    const box = target.getBoundingClientRect();
    const shelf = target.closest<HTMLElement>('[data-media-shelf]');
    shelf?.scrollTo({left: shelf.scrollLeft + box.left - position.left, behavior: 'instant'});
    window.scrollTo({top: window.scrollY + box.top - position.top, behavior: 'instant'});
    target.focus({preventScroll: true});
  };
}

export function useBrowsePosition(mainId: string) {
  const {key, pathname} = useLocation();
  const action = useNavigationType();
  const lastPath = useRef(pathname);
  const restore = useRef<Restore | null>(null);
  // Opaque history keys distinguish repeated visits, including different
  // filters. Keep this only in the signed-in shell, never in browser storage.
  const positions = useRef(new Map<string, Position>());

  function remember(event: MouseEvent<HTMLDivElement>) {
    if (event.button !== 0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    if (pathname !== '/' && pathname !== '/search' && !pathname.startsWith('/libraries/')) return;
    const link = event.target instanceof Element && event.target.closest<HTMLAnchorElement>('a[href^="/item/"]');
    if (!link || link.closest('[aria-busy="true"]')) return;
    const links = itemLinks(event.currentTarget);
    const index = links.indexOf(link);
    if (index < 0) return;
    const {top, left} = link.getBoundingClientRect();
    const saved = positions.current;
    saved.delete(key);
    saved.set(key, {
      item: link.pathname, index,
      occurrenceFromEnd: links.slice(index).filter(candidate => candidate.pathname === link.pathname).length,
      top, left, scrollY: window.scrollY,
    });
    if (saved.size > 32) saved.delete(saved.keys().next().value!);
  }

  useLayoutEffect(() => {
    const from = lastPath.current;
    lastPath.current = pathname;
    if (from === pathname) return;
    const main = document.getElementById(mainId);
    window.scrollTo({top: 0});
    main?.focus({preventScroll: true});

    const position = positions.current.get(key);
    if (!main || action !== 'POP' || position?.item !== from) return;
    const controller = new AbortController();
    const finish = () => {
      controller.abort();
      restore.current = null;
    };
    restore.current = restorePosition(main, position, finish);
    for (const event of ['wheel', 'touchstart', 'pointerdown', 'keydown']) {
      window.addEventListener(event, finish, {passive: true, signal: controller.signal});
    }
    return finish;
  }, [action, key, mainId, pathname]);

  return {remember, restore};
}

/** Wait for real results, including shelf controls measured after mount. */
export function useRestoreBrowsePosition(ready: boolean, loadMore?: () => void) {
  const restore = useOutletContext<RefObject<Restore | null> | null>();
  useEffect(() => {
    const pending = restore?.current;
    if (!ready || !pending) return;
    const frame = requestAnimationFrame(() => {
      if (restore?.current === pending) pending(loadMore);
    });
    return () => cancelAnimationFrame(frame);
  });
}
