import type { RouteRecordRaw } from 'vue-router'

export const workloadRoutes: RouteRecordRaw[] = [
  {
    path: '/workloads',
    name: 'workloads',
    component: () => import('../views/WorkloadsView.vue'),
  },
  {
    path: '/workloads/:workloadId/environments/:environmentId/deployments/:deploymentId',
    name: 'workload-detail',
    component: () => import('../views/WorkloadsView.vue'),
  },
]
