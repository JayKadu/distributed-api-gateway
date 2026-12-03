-- Sliding window counter: approximate, O(1) memory.
-- Keeps a count for the current and previous fixed window and weights the previous
-- one by how much of it still overlaps the sliding window.
-- KEYS[1] = hash key (field = window index, value = count)
-- ARGV[1] = limit (max requests per window)
-- ARGV[2] = window length in ms
-- Returns {allowed (0/1), remaining, retry-after in ms}
--
-- A single hash key (rather than one key per window) keeps the script Redis Cluster safe.

local key = KEYS[1]
local limit = tonumber(ARGV[1])
local window = tonumber(ARGV[2])

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local idx = math.floor(now / window)
local into_window = now - (idx * window)
local cur_field = string.format('%d', idx)
local prev_field = string.format('%d', idx - 1)

local cur = tonumber(redis.call('HGET', key, cur_field) or '0')
local prev = tonumber(redis.call('HGET', key, prev_field) or '0')
local weight = (window - into_window) / window
local estimated = prev * weight + cur

if estimated + 1 <= limit then
  redis.call('HINCRBY', key, cur_field, 1)
  redis.call('HDEL', key, string.format('%d', idx - 2))
  redis.call('PEXPIRE', key, window * 2)
  return {1, math.floor(limit - estimated - 1), 0}
end

-- Rejected: estimate when prev * weight + cur + 1 <= limit becomes true.
local retry_after
local headroom = limit - cur - 1
if prev <= 0 or headroom < 0 then
  -- Must wait for the next window, where today's count becomes the weighted "previous".
  retry_after = window - into_window
else
  local target_weight = headroom / prev
  local target_into = window - (target_weight * window)
  retry_after = target_into - into_window
end
return {0, 0, math.max(1, math.ceil(retry_after))}
