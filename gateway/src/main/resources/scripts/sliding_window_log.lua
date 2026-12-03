-- Sliding window log: exact, one sorted-set entry per accepted request.
-- KEYS[1] = sorted set key (score = timestamp ms)
-- ARGV[1] = limit (max requests per window)
-- ARGV[2] = window length in ms
-- ARGV[3] = unique member id for this request
-- Returns {allowed (0/1), remaining, retry-after in ms}
--
-- Memory is O(limit) per key, which is the trade-off against the counter variant.

local key = KEYS[1]
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])
local member = ARGV[3]

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

redis.call('ZREMRANGEBYSCORE', key, '-inf', now - window)
local count = redis.call('ZCARD', key)

if count < limit then
  redis.call('ZADD', key, now, member)
  redis.call('PEXPIRE', key, window)
  return {1, limit - count - 1, 0}
end

-- Rejected: the caller can retry once the oldest entry slides out of the window.
local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
local retry_after = 1
if oldest[2] ~= nil then
  retry_after = math.max(1, window - (now - tonumber(oldest[2])))
end
return {0, 0, retry_after}
