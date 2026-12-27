"""Transactional replay protection for requests sent by the phone."""
from hashlib import sha256
import json
from uuid import UUID

import frappe
from frappe.utils import now_datetime

CLAIM = "ADM Submission Claim"
FIELD = "client_request_id"
REQUEST_TYPES = {"ADM Trip", "ADM Service Request", "ADM Supply Request"}


def _claim(key):
    """Acquire an exclusive primary-key lock even when the claim already exists.

    The claim and request commit together. A failed save also rolls back a new
    claim. Neither connection relies on a snapshot opened before taking the lock.
    """
    now = now_datetime()
    user = frappe.session.user
    insert = """INSERT INTO `tabADM Submission Claim`
        (name, owner, modified_by, creation, modified, docstatus, idx)
        VALUES (%s, %s, %s, %s, %s, 0, 0)"""
    frappe.db.multisql({
        "mariadb": insert + " ON DUPLICATE KEY UPDATE name=name",
        "postgres": insert + " ON CONFLICT (name) DO UPDATE SET name=EXCLUDED.name",
    }, (key, user, user, now, now))
    return frappe.db.get_value(CLAIM, key, ["owner", "request_name", "payload_digest"],
                               as_dict=True, for_update=True)


def _legacy(doctype, request_id):
    """Preserve legacy UUID.digest rows without guessing among old duplicates."""
    # Legacy keys are from before this rollout. A locking range read here
    # would gap-lock the request index and deadlock unrelated UUID inserts.
    table = frappe.qb.DocType(doctype)
    rows = (frappe.qb.from_(table).select(table.name, table.status, table.owner, table.client_request_id)
            .where(table.client_request_id.like(request_id + ".%")).limit(2).run(as_dict=True))
    if len(rows) > 1:
        frappe.throw("This request ID has conflicting earlier submissions. Contact Administration before retrying.")
    return rows[0] if rows else None


def _save_mapping(key, name, digest):
    frappe.db.set_value(CLAIM, key, {"request_name": name, "payload_digest": digest},
                        update_modified=False)


def _replay(row, expected_digest, digest):
    if not row or row.owner != frappe.session.user:
        frappe.throw("Invalid request id", frappe.PermissionError)
    if expected_digest != digest:
        frappe.throw(f"This form was already submitted as {row.name}. Open a new form for different details")
    return {"name": row.name, "status": row.status, "already_saved": True}


def once(doctype, request_id, payload, create):
    """Save one request per type and UUID, including concurrent differing inputs."""
    if not request_id:
        return create(None)
    if doctype not in REQUEST_TYPES:
        frappe.throw("Unsupported request type")
    try:
        request_id = str(UUID(str(request_id)))
    except ValueError:
        frappe.throw("Invalid request id")
    digest = sha256(json.dumps(payload, sort_keys=True, default=str).encode()).hexdigest()[:32]
    key = f"{doctype}:{request_id}"
    claim = _claim(key)
    if claim.owner != frappe.session.user:
        frappe.throw("Invalid request id", frappe.PermissionError)
    if claim.request_name:
        row = frappe.db.get_value(doctype, claim.request_name, ["name", "status", "owner"],
                                  as_dict=True, for_update=True)
        return _replay(row, claim.payload_digest, digest)

    old = _legacy(doctype, request_id)
    if old:
        original_digest = old[FIELD].rsplit(".", 1)[1]
        replay = _replay(old, original_digest, digest)
        _save_mapping(key, old.name, original_digest)
        return replay

    result = create(f"{request_id}.{digest}")
    _save_mapping(key, result["name"], digest)
    return result
