import type { RouteRecordRaw } from 'vue-router'

export const controlRoutes: RouteRecordRaw[] = [
  {
    path: '/approvals',
    name: 'approvals',
    component: () => import('../views/ApprovalsView.vue'),
  },
  {
    path: '/approvals/:approvalId',
    name: 'approval-detail',
    component: () => import('../views/ApprovalsView.vue'),
  },
  {
    path: '/controls/cancellation',
    name: 'run-cancellation',
    component: () => import('../views/RunCancellationView.vue'),
  },
]
