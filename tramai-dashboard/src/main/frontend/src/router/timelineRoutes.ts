import type { RouteRecordRaw } from 'vue-router'

export const timelineRoutes: RouteRecordRaw[] = [
  {
    path: '/timeline',
    name: 'timeline',
    component: () => import('../views/RunTimelineView.vue'),
  },
  {
    path: '/workloads/:workloadId/environments/:environmentId/deployments/:deploymentId/runs/:workflowRunId/timeline',
    name: 'workload-run-timeline',
    component: () => import('../views/RunTimelineView.vue'),
  },
]
