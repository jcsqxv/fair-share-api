-- A join's audit entry names the membership it created, so it is filed under MEMBER, as leaving and
-- removal are; entries written before were filed under INVITE.
UPDATE audit_logs SET resource_type = 'MEMBER' WHERE action = 'MEMBER_JOINED' AND resource_type = 'INVITE';
