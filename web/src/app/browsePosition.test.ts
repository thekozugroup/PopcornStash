import {afterEach, describe, expect, it, vi} from 'vitest';
import {restorePosition} from './browsePosition';

const position = {item: '/item/selected', index: 3, occurrenceFromEnd: 1, top: 120, left: 20, scrollY: 640};

function list() {
  const scrollTo = vi.fn();
  vi.stubGlobal('window', {scrollY: 40, scrollTo});
  const links = [{pathname: '/item/first'}];
  const root = {querySelectorAll: () => links} as unknown as HTMLElement;
  const finish = vi.fn();
  return {restore: restorePosition(root, position, finish), finish, links, scrollTo};
}

afterEach(() => vi.unstubAllGlobals());

describe('returning to a media list', () => {
  it('follows the item when results move while its detail is open', () => {
    const {restore, links, scrollTo, finish} = list();
    const more = vi.fn();
    restore(more);
    expect(more).toHaveBeenCalledOnce();
    expect(scrollTo).not.toHaveBeenCalled();
    const target = {
      pathname: position.item, focus: vi.fn(), closest: () => null,
      getBoundingClientRect: () => ({top: 940, left: 20}),
    };
    // A new Continue watching entry now precedes the original shelf.
    links.unshift({pathname: position.item});
    links.push(target, {pathname: '/item/last'});
    restore(more);
    expect(scrollTo).toHaveBeenCalledWith({top: 860, behavior: 'instant'});
    expect(target.focus).toHaveBeenCalledWith({preventScroll: true});
    expect(finish).toHaveBeenCalledOnce();
    expect(more).toHaveBeenCalledOnce();
  });

  it('falls back to the old offset without paging forever if results stop growing', () => {
    const {restore, scrollTo, finish} = list();
    const more = vi.fn();
    restore(more);
    restore(more);
    expect(more).toHaveBeenCalledOnce();
    expect(scrollTo).toHaveBeenCalledWith({top: 640, behavior: 'instant'});
    expect(finish).toHaveBeenCalledOnce();
  });
});
