-- Token bucket, evaluated atomically inside Redis.
-- KEYS[1] = bucket key (hash with fields: tokens, ts)
-- ARGV[1] = capacity (max burst)
-- ARGV[2] = refill rate in tokens per second (may be fractional)
-- ARGV[3] = tokens requested
-- Returns {allowed (0/1), remaining tokens (floored), retry-after in ms}
--
-- The clock comes from Redis TIME, not from the gateway, so replicas with skewed
-- clocks still agree on how many tokens have been refilled.

local key = KEYS[1]
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])
local requested = tonumber(ARGV[3])

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local state = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(state[1])
local ts = tonumber(state[2])
if tokens == nil or ts == nil then
  tokens = capacity
  ts = now
end

local elapsed = math.max(0, now - ts)
tokens = math.min(capacity, tokens + (elapsed * rate / 1000))

local allowed = 0
local retry_after = 0
if tokens >= requested then
  tokens = tokens - requested
  allowed = 1
else
  retry_after = math.ceil((requested - tokens) * 1000 / rate)
end

redis.call('HSET', key, 'tokens', tokens, 'ts', now)
-- Once the bucket would be full again the key carries no information, so let it expire.
redis.call('PEXPIRE', key, math.ceil(capacity * 1000 / rate) + 1000)

return {allowed, math.floor(tokens), retry_after}
