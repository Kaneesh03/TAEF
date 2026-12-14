export interface DashboardSession {
  token: string;
  principal: string;
  role: string;
  authorizedAppIds: string[];
  expiresAt: string;
}

export interface AppSummary {
  appId: string;
  name: string;
  ownerEmail: string;
  createdAt: string;
  totalTransactions: number;
  activeParticipantsCount: number;
}

export interface OverviewMetrics {
  appId: string;
  totalTransactions: number;
  countsByState: Record<string, number>;
  waitingCount: number;
  manualEscalationCount: number;
  recoveredCompletedCount: number;
  recoveredCompensatedCount: number;
  runningCount: number;
  timestamp: string;
}

export interface TransactionItem {
  transactionId: string;
  orderId: string;
  appId: string;
  currentState: string;
  retryCount: number;
  nextRetryAt: string | null;
  createdAt: string;
  updatedAt: string;
  recoveryStatus: string;
}

export interface TransactionListPage {
  transactions: TransactionItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface AuditTimelineEntry {
  timestamp: string;
  eventType: string;
  category: string;
  description: string;
  details?: Record<string, unknown>;
}

export interface DerivedFusionSnapshot {
  available: boolean;
  decidedState: string | null;
  confidence: number | null;
  scoresByState: Record<string, number>;
  evidenceCount: number;
  message: string;
}

export interface DerivedDecisionSnapshot {
  available: boolean;
  decision: string | null;
  confidence: number | null;
  appliedThreshold: number | null;
  reason: string;
  requiresMoreEvidence: boolean | null;
  message: string;
}

export interface ReservationSummary {
  resourceId: string;
  status: string;
  reservedAt: string;
  expiresAt: string | null;
}

export interface TransactionAuditData {
  transaction: {
    transactionId: string;
    orderId: string;
    status: string;
    retryCount: number;
    nextRetryAt: string | null;
    createdAt: string;
    updatedAt: string;
  };
  timeline: AuditTimelineEntry[];
  latestFusion: DerivedFusionSnapshot | null;
  latestDecision: DerivedDecisionSnapshot | null;
  reservations: ReservationSummary[];
  recoveryActions?: {
    participantId: string;
    action: string;
    attempts: number;
    lastHttpStatus: number | null;
    acknowledgedAt: string | null;
  }[];
}

export interface ParticipantConfig {
  participantId: string;
  baseUrl: string;
  statusQueryPath: string;
  recoveryActionPath?: string;
  supportedActions: string;
  initialReliability: number;
  timeoutMs: number;
}

