/**
 * The router must stay mounted when the session changes. Its root route
 * owns the session and clears private layers without losing navigation.
 */
import {Theme} from '@astryxdesign/core/theme';
import {LinkProvider} from '@astryxdesign/core/Link';
import {RouterProvider} from 'react-router/dom';
import {defaultThemeSlug, themes} from '../astryx-themes';
import {RouterLink} from '../components/RouterLink';
import {createAppRouter} from './router';

const router = createAppRouter();

export function App() {
  return (
    <Theme theme={themes[defaultThemeSlug]} mode="system">
      <LinkProvider component={RouterLink}>
        <RouterProvider router={router} />
      </LinkProvider>
    </Theme>
  );
}
