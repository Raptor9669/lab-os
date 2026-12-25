import { createRootRoute, createRoute, createRouter, redirect } from '@tanstack/react-router';
import { LabPage } from '../features/labs/lab-page';
import { LabsPage } from '../features/labs/labs-page';
import { SetUpLabPage } from '../features/labs/set-up-page';
import { UndeliveredPage } from '../features/undelivered/undelivered-page';
import { NotFound } from './not-found';
import { Shell } from './shell';
import { takeReturnPath } from './sign-in';

const rootRoute = createRootRoute({ component: Shell, notFoundComponent: NotFound });

/** The front door: back to the screen sign-in interrupted, or to the labs. */
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: () => {
    const returnPath = takeReturnPath();
    if (returnPath === undefined) redirect({ to: '/labs', replace: true, throw: true });
    else redirect({ href: returnPath, replace: true, throw: true });
  },
});

const labsRoute = createRoute({ getParentRoute: () => rootRoute, path: '/labs', component: LabsPage });

const setUpLabRoute = createRoute({ getParentRoute: () => rootRoute, path: '/labs/new', component: SetUpLabPage });

export const labRoute = createRoute({ getParentRoute: () => rootRoute, path: '/labs/$labId', component: LabPage });

const undeliveredRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/undelivered',
  component: UndeliveredPage,
});

const routeTree = rootRoute.addChildren([indexRoute, labsRoute, setUpLabRoute, labRoute, undeliveredRoute]);

export function createAppRouter() {
  // Another lab's screen starts afresh, with nothing typed or announced for the first.
  return createRouter({ routeTree, defaultRemountDeps: ({ params }) => params });
}

declare module '@tanstack/react-router' {
  interface Register {
    router: ReturnType<typeof createAppRouter>;
  }

  interface HistoryState {
    /** Whether the lab was set up just now, for the lab's screen to confirm. */
    justSetUp?: boolean;
  }
}
