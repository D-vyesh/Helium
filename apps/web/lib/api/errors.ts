/**
 * Typed API errors. The frontend never fabricates data: every failed request
 * surfaces one of these errors to the UI layer.
 */

export type ProblemDetail = {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
};

const STATUS_MESSAGES: Record<number, string> = {
  400: "Some of the details weren't accepted. Check them and try again.",
  401: "Your session has ended. Log in again to continue.",
  403: "Your account doesn't have permission to do that.",
  404: "We couldn't find that. It may have been removed.",
  409: "That changed while you were working. Refresh and try again.",
  422: "Some of the details weren't accepted. Check them and try again.",
  429: "Too many attempts. Wait a moment, then try again.",
  500: "Something went wrong on our side. Try again in a moment.",
  503: "Helium is temporarily unavailable. Try again in a moment."
};

export class ApiError extends Error {
  readonly status: number;
  readonly title: string;
  readonly detail: string;
  readonly problem: ProblemDetail | null;

  constructor(status: number, problem: ProblemDetail | null, fallbackDetail?: string) {
    const detail = problem?.detail ?? fallbackDetail ?? STATUS_MESSAGES[status] ?? `Request failed with status ${status}.`;
    super(detail);
    this.name = "ApiError";
    this.status = status;
    this.title = problem?.title ?? STATUS_MESSAGES[status] ?? "Request failed";
    this.detail = detail;
    this.problem = problem;
  }

  get isUnauthorized(): boolean {
    return this.status === 401;
  }

  get isForbidden(): boolean {
    return this.status === 403;
  }

  get isRetryable(): boolean {
    return this.status === 429 || this.status === 503 || this.status === 500;
  }
}

export class NetworkError extends Error {
  constructor(cause?: unknown) {
    super("Can't reach Helium. Check your connection and try again.");
    this.name = "NetworkError";
    this.cause = cause;
  }
}

export class ApiConfigurationError extends Error {
  constructor() {
    super("This site isn't connected to the Helium API (NEXT_PUBLIC_HELIUM_API_BASE_URL is not set).");
    this.name = "ApiConfigurationError";
  }
}

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError;
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) return error.detail;
  if (error instanceof NetworkError || error instanceof ApiConfigurationError) return error.message;
  if (error instanceof Error) return error.message;
  return "Something went wrong. Try again.";
}
