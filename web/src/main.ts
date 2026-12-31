import { requestHeaders, shouldRefresh, queueFilter } from "./workflow";
import { Component, ChangeDetectorRef } from "@angular/core";
import { bootstrapApplication } from "@angular/platform-browser";
import { CommonModule } from "@angular/common";
import { FormsModule } from "@angular/forms";

@Component({
  selector: "credit-app",
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: "./view.html",
})
class Desk {
  constructor(private cd: ChangeDetectorRef) {}
  token = "";
  role = "";
  username = "";
  password = "";
  busy = false;
  error = "";
  page = "Overview";
  filter = "";
  offset = 0;
  pages = ["Overview", "Applications", "Manual review", "Policy"];
  states = ["QUEUED", "APPROVED", "MANUAL_REVIEW", "REJECTED", "FAILED"];
  fields = ["income", "liabilities", "obligations", "amount", "months"];
  labels = [
    "Monthly income",
    "Monthly debt payments",
    "Other monthly obligations",
    "Requested principal",
    "Term in months",
  ];
  rows: any[] = [];
  loan: any;
  profile: any = {};
  edit = false;
  key = "";
  policy: any = {};
  versions: any[] = [];
  reason = "VERIFIED";
  async request(path: string, body?: unknown, method = body ? "POST" : "GET") {
    const headers = requestHeaders(path, method, this.token, this.key);
    const response = await fetch(path, {
      headers,
      method,
      body: body ? JSON.stringify(body) : undefined,
    });
    if (!response.ok) {
      if (response.status === 401) {
        this.token = "";
        this.rows = [];
        this.loan = null;
        this.profile = {};
        this.role = "";
        this.page = "Overview";
        this.key = "";
      }
      throw Error(
        (
          {
            401: "Check your login or sign in again.",
            403: "Access denied.",
            409: "Record changed, key reused or username taken.",
            400: "Check the required fields and limits.",
            429: "Too many requests. Try again shortly.",
          } as any
        )[response.status] || "Request failed. Please retry.",
      );
    }
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  }
  async run(task: () => Promise<void>) {
    if (this.busy) return;
    this.busy = true;
    this.error = "";
    try {
      await task();
    } catch (e: any) {
      this.error = e.message;
    } finally {
      this.busy = false;
      this.cd.detectChanges();
    }
  }
  login(register: boolean) {
    this.run(async () => {
      const c = { username: this.username, password: this.password };
      if (register) await this.request("/auth/register", c);
      const session = await this.request("/auth/login", c);
      this.password = "";
      this.token = session.token;
      this.role = session.role;
      await this.load("Overview");
    });
  }
  logout() {
    location.reload();
  }
  go(name: string, n = 0) {
    this.run(() => this.load(name, n));
  }
  async load(name: string, n = 0) {
    if (name === "Policy") {
      this.versions = await this.request("/api/policies");
      const p = this.versions[0];
      this.policy = {
        minimum: p.minimum,
        ceiling: p.ceiling,
        reviewAt: p.review_at,
        rejectAt: p.reject_at,
      };
    } else {
      this.filter = queueFilter(name, this.page, this.filter);
      this.rows = await this.request(
        "/api/loans?status=" + this.filter + "&page=" + n,
      );
      this.offset = n;
    }
    this.page = name;
  }
  count(s: string) {
    return this.rows.filter((r) => r.status === s).length;
  }
  form(edit = false) {
    if (this.busy) return;
    this.error = "";
    this.edit = edit;
    this.key = crypto.randomUUID();
    this.profile = edit ? { ...this.loan.profile } : { employment: "SALARIED" };
    this.page = edit ? "Revise application" : "New application";
  }
  submit() {
    this.run(async () => {
      const id = this.edit
        ? this.loan.id
        : (await this.request("/api/loans", this.profile)).id;
      if (this.edit)
        await this.request(
          "/api/loans/" + id + "?revision=" + this.loan.revision,
          this.profile,
          "PUT",
        );
      await this.detail(id);
    });
  }
  private refreshTimer?: number;
  async detail(id: string, attempts = 0) {
    window.clearTimeout(this.refreshTimer);
    this.loan = await this.request("/api/loans/" + id);
    this.page = "Application details";
    const active = () =>
      shouldRefresh(this.page, this.loan?.id, id, this.loan?.status, attempts);
    if (active())
      this.refreshTimer = window.setTimeout(() => {
        if (active()) this.run(() => this.detail(id, attempts + 1));
      }, 1500);
  }
  open(id: string) {
    this.run(() => this.detail(id));
  }
  review(outcome: string) {
    this.run(async () => {
      const l = this.loan;
      await this.request(
        "/api/" +
          l.id +
          (outcome === "retry" ? "/retry" : "/review?revision=" + l.revision),
        outcome === "retry" ? {} : { outcome, reason: this.reason },
      );
      await this.detail(l.id);
    });
  }
  save() {
    this.run(async () => {
      await this.request("/api/policies", this.policy);
      await this.load("Policy");
    });
  }
}
bootstrapApplication(Desk);
